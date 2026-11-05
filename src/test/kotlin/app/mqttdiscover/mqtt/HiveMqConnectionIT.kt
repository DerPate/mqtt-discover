package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import app.mqttdiscover.tls.TlsMaterialLoader
import com.hivemq.client.mqtt.MqttClientState
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HiveMqConnectionIT {
    private val pki = TestPki(Files.createTempDirectory("pki"))
    private val broker = HiveMqTlsBroker(pki)
    private val loader = TlsMaterialLoader()
    private val factory = HiveMqConnectionFactory()

    @BeforeAll fun start() {
        broker.start()
    }

    @AfterAll fun stop() {
        broker.stop()
    }

    private class Inbox : ConnectionListener {
        val records = Channel<MessageRecord>(Channel.UNLIMITED)
        override fun onMessage(record: MessageRecord) {
            records.trySend(record)
        }
        override fun onConnectionLost(cause: Throwable?) {}
    }

    private fun profile(
        version: MqttVersion,
        identity: IdentityReference,
        trust: TrustConfig = TrustConfig.CaFile(pki.caPem),
        host: String = broker.host,
        port: Int = broker.port,
    ) = EnvironmentProfile("p", "test", host, port, "it-" + System.nanoTime(), version, trust, identity, null, emptyList())

    private fun pemIdentity(ca: TestPki.Ca = pki.ca) = HiveMqTlsBroker.clientFiles(pki, ca = ca).let {
        IdentityReference.PemFiles(it.cert, it.key)
    }

    private fun connection(p: EnvironmentProfile, inbox: ConnectionListener = Inbox(), secret: CharArray? = null) =
        factory.create(p, loader.load(p, secret), Generation(1), null, null, inbox)

    @Test
    fun `mqtt 5 over mTLS with PEM connects and receives properties`() = runBlocking {
        val inbox = Inbox()
        val c = connection(profile(MqttVersion.V5, pemIdentity()), inbox)
        assertIs<ConnectResult.Connected>(c.connect())
        assertEquals(
            listOf(SubscribeOutcome.Granted("props/#", Qos.AT_LEAST_ONCE)),
            c.subscribe(listOf(SubscriptionSpec("props/#", Qos.AT_LEAST_ONCE))),
        )
        broker.helperClient().use { h ->
            h.publishWith().topic("props/a").qos(MqttQos.AT_LEAST_ONCE).payload("hello".toByteArray())
                .contentType(
                    "application/json",
                ).payloadFormatIndicator(com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PayloadFormatIndicator.UTF_8)
                .messageExpiryInterval(60).correlationData(byteArrayOf(0, 1, 2)).responseTopic("props/reply")
                .userProperties().add("a", "1").add("a", "2").add("b", "3").applyUserProperties().send()
        }
        val r = withTimeout(10.seconds) { inbox.records.receive() }
        assertEquals("props/a", r.topic)
        assertEquals("hello", r.payload!!.copyBytes().decodeToString())
        assertEquals(5, r.payloadSize)
        assertEquals(Generation(1), r.generation)
        val p = r.properties!!
        assertEquals("application/json", p.contentType)
        assertEquals(PayloadFormat.UTF_8, p.payloadFormat)
        assertTrue(p.messageExpirySeconds!! in 55..60)
        assertEquals("props/reply", p.responseTopic)
        assertContentEquals(byteArrayOf(0, 1, 2), p.correlationData!!.copyBytes())
        assertEquals(listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3")), p.userProperties)
        c.disconnect()
    }

    @Test
    fun `mqtt 3_1_1 over mTLS with PFX connects and receives retained`() = runBlocking {
        broker.helperClient().use { h ->
            h.publishWith().topic("v3/r").qos(MqttQos.AT_LEAST_ONCE).retain(true).payload("x".toByteArray()).send()
        }
        val pw = "pw".toCharArray()
        val bundle = pki.writePkcs12("explorer" to pki.clientCert("explorer"), password = pw)
        val inbox = Inbox()
        val c = connection(profile(MqttVersion.V3_1_1, IdentityReference.Pkcs12(bundle, "explorer")), inbox, pw)
        val connected = assertIs<ConnectResult.Connected>(c.connect())
        assertEquals(BrokerCapabilities(null, null, null), connected.capabilities)
        c.subscribe(listOf(SubscriptionSpec("v3/#", Qos.AT_LEAST_ONCE)))
        val r = withTimeout(10.seconds) { inbox.records.receive() }
        assertTrue(r.retain)
        assertNull(r.properties)
        c.disconnect()
    }

    @Test
    fun `wrong host name is reported`() = runBlocking {
        HiveMqTlsBroker(pki, serverSan = "wrong.example").start().use { wrong ->
            val r = connection(profile(MqttVersion.V5, pemIdentity(), host = wrong.host, port = wrong.port)).connect()
            assertEquals(ConnectResult.Failed(ConnectError.HostnameMismatch(wrong.host)), r)
        }
    }

    @Test
    fun `untrusted broker is reported`() = runBlocking {
        val otherCa = pki.newCa("other-root")
        val trust = TrustConfig.CaFile(pki.writeCerts("other-ca", listOf(otherCa.cert)))
        assertEquals(
            ConnectResult.Failed(ConnectError.UntrustedServer),
            connection(profile(MqttVersion.V5, pemIdentity(), trust)).connect(),
        )
    }

    @Test
    fun `foreign client certificate is reported`() = runBlocking {
        val foreign = pemIdentity(pki.newCa("foreign-root"))
        assertEquals(ConnectResult.Failed(ConnectError.ClientCertificateRejected), connection(profile(MqttVersion.V5, foreign)).connect())
    }

    @Test
    fun `closed port is unreachable within the timeout`() = runBlocking {
        val freePort = ServerSocket(0).use { it.localPort }
        lateinit var r: ConnectResult
        val took = measureTime { r = connection(profile(MqttVersion.V5, pemIdentity(), host = "localhost", port = freePort)).connect() }
        assertEquals(ConnectResult.Failed(ConnectError.Unreachable("localhost", freePort)), r)
        assertTrue(took < 11.seconds, "took $took")
    }

    @Test
    fun `subscribe returns granted qos per filter`() = runBlocking {
        val c = connection(profile(MqttVersion.V5, pemIdentity()))
        c.connect()
        val out = c.subscribe(listOf(SubscriptionSpec("g/a", Qos.AT_MOST_ONCE), SubscriptionSpec("g/b/#", Qos.EXACTLY_ONCE)))
        assertEquals(listOf(SubscribeOutcome.Granted("g/a", Qos.AT_MOST_ONCE), SubscribeOutcome.Granted("g/b/#", Qos.EXACTLY_ONCE)), out)
        assertEquals(listOf(UnsubscribeOutcome.Removed("g/a")), c.unsubscribe(listOf("g/a")))
        c.disconnect()
    }

    @Test
    fun `connect cancelled mid-handshake is closed once it completes`() = runBlocking {
        val c = connection(profile(MqttVersion.V5, pemIdentity())) as HiveMq5Connection
        broker.pause()
        try {
            val pending = launch { c.connect() }
            delay(1_500)
            pending.cancel()
            c.disconnect()
        } finally {
            broker.unpause()
        }
        withTimeout(15.seconds) { while (c.clientState.isConnectedOrReconnect && c.clientState != MqttClientState.CONNECTED) delay(100) }
        delay(3_000)
        assertEquals(MqttClientState.DISCONNECTED, c.clientState)
    }

    private fun modeProfile(
        security: SecurityMode,
        port: Int,
        transport: Transport = Transport.Tcp,
        version: MqttVersion = MqttVersion.V5,
    ) = profile(version, pemIdentity()).copy(port = port, transport = transport, security = security)

    private suspend fun roundTrip(p: EnvironmentProfile) {
        val inbox = Inbox()
        val c = connection(p, inbox)
        val result = c.connect()
        assertIs<ConnectResult.Connected>(result, result.toString())
        c.subscribe(listOf(SubscriptionSpec("rt/#", Qos.AT_LEAST_ONCE)))
        broker.helperClient().use { h -> h.publishWith().topic("rt/x").qos(MqttQos.AT_LEAST_ONCE).payload("hi".toByteArray()).send() }
        val r = withTimeout(10.seconds) { inbox.records.receive() }
        assertEquals("rt/x", r.topic)
        assertEquals("hi", r.payload!!.copyBytes().decodeToString())
        c.disconnect()
    }

    @Test
    fun `mqtt 5 over plain tcp`() = runBlocking { roundTrip(modeProfile(SecurityMode.NONE, broker.plainPort)) }

    @Test
    fun `mqtt 5 over tls without client certificate`() = runBlocking { roundTrip(modeProfile(SecurityMode.TLS, broker.tlsOnlyPort)) }

    @Test
    fun `mqtt 5 over websocket`() = runBlocking { roundTrip(modeProfile(SecurityMode.NONE, broker.wsPort, Transport.WebSocket())) }

    @Test
    fun `mqtt 5 over secure websocket with tls`() =
        runBlocking { roundTrip(modeProfile(SecurityMode.TLS, broker.wssPort, Transport.WebSocket())) }

    @Test
    fun `mqtt 5 over secure websocket with mtls`() =
        runBlocking { roundTrip(modeProfile(SecurityMode.MTLS, broker.wssPort, Transport.WebSocket())) }

    @Test
    fun `mqtt 3 over websocket`() =
        runBlocking { roundTrip(modeProfile(SecurityMode.NONE, broker.wsPort, Transport.WebSocket(), MqttVersion.V3_1_1)) }

    @Test
    fun `tls profile on the mtls-only listener is refused`() = runBlocking {
        assertIs<ConnectResult.Failed>(connection(modeProfile(SecurityMode.TLS, broker.port)).connect())
        Unit
    }

    @Test
    fun `wrong websocket path fails`() = runBlocking {
        assertIs<ConnectResult.Failed>(connection(modeProfile(SecurityMode.NONE, broker.wsPort, Transport.WebSocket("/nope"))).connect())
        Unit
    }
}
