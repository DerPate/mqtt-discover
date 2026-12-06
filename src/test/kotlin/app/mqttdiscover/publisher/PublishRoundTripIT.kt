package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionListener
import app.mqttdiscover.mqtt.HiveMqConnectionFactory
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.mqtt.PublishOutcome
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PublishRoundTripIT {
    private val pki = TestPki(Files.createTempDirectory("pki"))
    private val broker = HiveMqTlsBroker(pki)
    private val limited = HiveMqTlsBroker(pki, retainAvailable = false, maxQos = 1)
    private val loader = TlsMaterialLoader()
    private val factory = HiveMqConnectionFactory()

    @BeforeAll fun start() {
        broker.start()
        limited.start()
    }

    @AfterAll fun stop() {
        broker.stop()
        limited.stop()
    }

    private class Inbox : ConnectionListener {
        val records = Channel<MessageRecord>(Channel.UNLIMITED)
        override fun onMessage(record: MessageRecord) {
            records.trySend(record)
        }
        override fun onConnectionLost(cause: Throwable?) {}
    }

    private val identity by lazy { HiveMqTlsBroker.clientFiles(pki).let { IdentityReference.PemFiles(it.cert, it.key) } }

    private suspend fun open(
        version: MqttVersion = MqttVersion.V5,
        inbox: Inbox = Inbox(),
        on: HiveMqTlsBroker = broker,
    ): Pair<MqttConnection, ConnectResult.Connected> {
        val p =
            EnvironmentProfile(
                "p", "test", on.host, on.port, "rt-" + System.nanoTime(), version,
                TrustConfig.CaFile(
                    pki.caPem,
                ),
                identity, null, emptyList(),
            )
        val c = factory.create(p, loader.load(p, null), Generation(1), null, null, inbox)
        return c to assertIs<ConnectResult.Connected>(c.connect())
    }

    private suspend fun publish(request: PublishRequest, version: MqttVersion = MqttVersion.V5): PublishOutcome {
        val (c, _) = open(version)
        try {
            return c.publish(request)
        } finally {
            c.disconnect()
        }
    }

    /** A new subscriber that collects what arrives on [filter] within [waitMs]. */
    private suspend fun fresh(filter: String, waitMs: Long = 2_000, version: MqttVersion = MqttVersion.V5): List<MessageRecord> {
        val inbox = Inbox()
        val (c, _) = open(version, inbox)
        try {
            c.subscribe(listOf(SubscriptionSpec(filter, Qos.AT_LEAST_ONCE)))
            val out = ArrayList<MessageRecord>()
            withTimeoutOrNull(waitMs) { while (true) out += inbox.records.receive() }
            return out
        } finally {
            c.disconnect()
        }
    }

    private fun req(
        topic: String,
        payload: ByteArray,
        retain: Boolean = false,
        props: PublishProperties? = PublishProperties(),
        qos: Qos = Qos.AT_LEAST_ONCE,
    ) = PublishRequest(topic, Payload.takeOwnership(payload), qos, retain, props)

    @Test
    fun `mqtt 5 properties round trip`() = runBlocking {
        val inbox = Inbox()
        val (sub, _) = open(inbox = inbox)
        sub.subscribe(listOf(SubscriptionSpec("rt/props", Qos.AT_LEAST_ONCE)))
        val ups = listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3"))
        val out = publish(
            req(
                "rt/props",
                "{}".encodeToByteArray(),
                props = PublishProperties(
                    contentType = "application/json",
                    responseTopic = "rt/reply",
                    correlationData = Payload.takeOwnership(byteArrayOf(0x00, 0xFF.toByte(), 0x10)),
                    userProperties = ups,
                ),
            ),
        )
        assertEquals(PublishOutcome.Acknowledged("PUBACK Success (0x00)"), out)
        val r = withTimeout(10.seconds) { sub.let { inbox.records.receive() } }
        sub.disconnect()
        val p = r.properties!!
        assertEquals(ups, p.userProperties)
        assertEquals("application/json", p.contentType)
        assertEquals("rt/reply", p.responseTopic)
        assertContentEquals(byteArrayOf(0x00, 0xFF.toByte(), 0x10), p.correlationData!!.copyBytes())
    }

    @Test
    fun `property-only messages from a real broker stay within a small storage budget`() = runBlocking {
        val inbox = Inbox()
        val (sub, _) = open(inbox = inbox)
        sub.subscribe(listOf(SubscriptionSpec("rt/props-only", Qos.AT_LEAST_ONCE)))
        val big = PublishProperties(
            correlationData = Payload.takeOwnership(ByteArray(16_000)),
            userProperties = listOf(UserProperty("k", "v".repeat(16_000))),
        )
        val (pub, _) = open()
        repeat(20) { pub.publish(req("rt/props-only", ByteArray(0), props = big)) }
        pub.disconnect()
        val received = withTimeout(30.seconds) { List(20) { inbox.records.receive() } }
        sub.disconnect()
        val limits = app.mqttdiscover.core.RuntimeLimits(payloadBudgetBytes = 200_000)
        val ingress = app.mqttdiscover.runtime.IngressQueue(limits)
        app.mqttdiscover.runtime.stateOwnerThread("state-owner-test").use { thread ->
            val owner = app.mqttdiscover.runtime.StateOwner(limits, ingress, thread)
            owner.start(this)
            received.forEach {
                assertTrue(app.mqttdiscover.runtime.RecordFootprint.propertiesBytes(it.properties) > 32_000)
                ingress.offer(it)
            }
            withTimeout(10.seconds) { while (owner.processedCount < 20) kotlinx.coroutines.delay(10) }
            owner.withState {
                assertTrue(ledger.usedBytes in 1..200_000, "used ${ledger.usedBytes}")
                assertTrue(history.evicted > 0)
            }
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun `qos 0 and qos 2 outcomes`() = runBlocking {
        assertEquals(PublishOutcome.Submitted, publish(req("rt/q", "x".encodeToByteArray(), qos = Qos.AT_MOST_ONCE)))
        // Without subscribers the broker answers with the success code 0x10, and the outcome says so.
        assertEquals(
            PublishOutcome.Acknowledged("PUBREC No matching subscribers (0x10)"),
            publish(req("rt/q", "x".encodeToByteArray(), qos = Qos.EXACTLY_ONCE)),
        )
        val (sub, _) = open()
        sub.subscribe(listOf(SubscriptionSpec("rt/q", Qos.EXACTLY_ONCE)))
        val withSubscriber = publish(req("rt/q", "x".encodeToByteArray(), qos = Qos.EXACTLY_ONCE))
        sub.disconnect()
        println("QoS 2 outcome with a subscriber: $withSubscriber")
        // HiveMQ client 1.4.1 completes a QoS 2 publish at PUBREC (D14), so the outcome names PUBREC only.
        assertEquals(PublishOutcome.Acknowledged("PUBREC Success (0x00)"), withSubscriber)
    }

    @Test
    fun `expiry omitted vs zero`() = runBlocking {
        publish(req("rt/exp/omitted", "kept".encodeToByteArray(), retain = true, props = PublishProperties(messageExpirySeconds = null)))
        publish(req("rt/exp/zero", "gone".encodeToByteArray(), retain = true, props = PublishProperties(messageExpirySeconds = 0)))
        assertEquals(listOf("kept"), fresh("rt/exp/omitted").map { it.payload!!.copyBytes().decodeToString() })
        assertEquals(emptyList(), fresh("rt/exp/zero"))
    }

    @Test
    fun `payload format indicator omitted vs unspecified`() = runBlocking {
        publish(req("rt/pfi/omitted", "a".encodeToByteArray(), retain = true, props = PublishProperties(payloadFormat = null)))
        publish(
            req(
                "rt/pfi/unspecified",
                "a".encodeToByteArray(),
                retain = true,
                props = PublishProperties(payloadFormat = PayloadFormat.UNSPECIFIED),
            ),
        )
        publish(req("rt/pfi/utf8", "a".encodeToByteArray(), retain = true, props = PublishProperties(payloadFormat = PayloadFormat.UTF_8)))
        val seen = fresh("rt/pfi/#").associate { it.topic to it.properties!!.payloadFormat }
        println("D13 payload format indicator as received: $seen")
        assertNull(seen["rt/pfi/omitted"])
        assertEquals(PayloadFormat.UTF_8, seen["rt/pfi/utf8"])
        assertEquals(PayloadFormat.UNSPECIFIED, seen["rt/pfi/unspecified"])
    }

    @Test
    fun `empty retained publish clears exact topic only`() = runBlocking {
        publish(req("rt/clear", "a".encodeToByteArray(), retain = true))
        publish(req("rt/clear/child", "c".encodeToByteArray(), retain = true))
        assertEquals(
            PublishOutcome.Acknowledged("PUBACK No matching subscribers (0x10)"),
            publish(req("rt/clear", ByteArray(0), retain = true)),
        )
        assertEquals(emptyList(), fresh("rt/clear"))
        assertEquals(listOf("c"), fresh("rt/clear/child").map { it.payload!!.copyBytes().decodeToString() })
    }

    @Test
    fun `empty non-retained publish keeps retained value`() = runBlocking {
        publish(req("rt/keep", "a".encodeToByteArray(), retain = true))
        publish(req("rt/keep", ByteArray(0), retain = false))
        assertEquals(listOf("a"), fresh("rt/keep").map { it.payload!!.copyBytes().decodeToString() })
    }

    @Test
    fun `25 MB JSON and text publish and receive byte-exact`() = runBlocking {
        val unit = """{"id":12345,"name":"sensor-ä","v":[1,2,3]},""".encodeToByteArray()
        val json = ByteArray(25_000_000).also { b ->
            b[0] = '['.code.toByte()
            for (i in 1 until b.size - 2) {
                b[i] =
                    unit[(i - 1) % unit.size]
            }
            b[b.size - 2] = '0'.code.toByte()
            b[b.size - 1] = ']'.code.toByte()
        }
        val text = ByteArray(25_000_000) { ('a' + it % 26).code.toByte() }
        val inbox = Inbox()
        val (sub, _) = open(inbox = inbox)
        sub.subscribe(listOf(SubscriptionSpec("rt/big/#", Qos.AT_LEAST_ONCE)))
        val sha = { b: ByteArray -> MessageDigest.getInstance("SHA-256").digest(b).toList() }
        for ((topic, bytes) in listOf("rt/big/json" to json, "rt/big/text" to text)) {
            val fromDraft = DraftValidator.toRequest(
                PublisherDraft(
                    1,
                    "p",
                    topic,
                    DraftPayload.Original(Payload.takeOwnership(bytes.copyOf()), OriginalReason.ABOVE_EDIT_LIMIT),
                    Qos.AT_LEAST_ONCE,
                    false,
                    DraftProperties(),
                ),
                MqttVersion.V5,
            )
            assertIs<PublishOutcome.Acknowledged>(publish(fromDraft))
            val r = withTimeout(30.seconds) { inbox.records.receive() }
            assertEquals(topic, r.topic)
            assertEquals(sha(bytes), sha(r.payload!!.copyBytes()))
        }
        sub.disconnect()
    }

    @Test
    fun `mqtt 3_1_1 empty retained clear works`() = runBlocking {
        assertEquals(
            PublishOutcome.Acknowledged("PUBACK received"),
            publish(req("rt/v3", "a".encodeToByteArray(), retain = true, props = null), MqttVersion.V3_1_1),
        )
        assertEquals(1, fresh("rt/v3", version = MqttVersion.V3_1_1).size)
        publish(req("rt/v3", ByteArray(0), retain = true, props = null), MqttVersion.V3_1_1)
        assertEquals(emptyList(), fresh("rt/v3", version = MqttVersion.V3_1_1))
    }

    @Test
    fun `broker without retain or with max qos 1 is reported before dispatch`() = runBlocking {
        val (c, connected) = open(on = limited)
        c.disconnect()
        val caps: BrokerCapabilities = connected.capabilities
        val d = PublisherDraft(1, "p", "t", DraftPayload.Text("x", TextFormat.TEXT), Qos.EXACTLY_ONCE, true, DraftProperties())
        val errors = DraftValidator.validate(d, MqttVersion.V5, caps)
        assertEquals("This broker accepts QoS up to 1.", errors[DraftField.QOS])
        assertEquals("This broker doesn’t support retained messages.", errors[DraftField.RETAIN])
    }
}
