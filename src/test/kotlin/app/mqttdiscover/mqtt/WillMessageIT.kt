package app.mqttdiscover.mqtt

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.ConnectionOptions
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.WillOptions
import app.mqttdiscover.profiles.WillProperties
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TcpProxy
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import com.hivemq.client.mqtt.MqttGlobalPublishFilter
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Last Will against HiveMQ CE (design §3.7, D36): a normal Disconnect suppresses it, an abrupt transport loss
 * publishes it, retained and binary Wills arrive as configured, and the MQTT 5 Will delay follows session expiry.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WillMessageIT {
    private val broker = HiveMqTlsBroker(TestPki(Files.createTempDirectory("pki")))

    @BeforeAll fun start() {
        broker.start()
    }

    @AfterAll fun stop() {
        broker.stop()
    }

    private class Session(proxyPort: Int, private val profile: EnvironmentProfile) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val connections = ConnectionManager(HiveMqConnectionFactory(), TlsMaterialLoader(), SessionSecrets(), scope)
        val target = profile.copy(host = "127.0.0.1", port = proxyPort)

        suspend fun connect() {
            connections.connect(target)
            withTimeout(20.seconds) { connections.state.first { it is ConnectionState.Connected } }
        }

        suspend fun disconnect() {
            connections.disconnect()
            withTimeout(20.seconds) { connections.state.first { it is ConnectionState.Disconnected } }
        }

        override fun close() {
            runBlocking { connections.close() }
            scope.cancel()
        }
    }

    /** A plain client watching [topic]; [next] waits up to [seconds] for the Will. */
    private inner class Observer(topic: String) : AutoCloseable {
        private val client: Mqtt5BlockingClient = broker.helperClient()
        private val publishes = client.publishes(MqttGlobalPublishFilter.ALL)

        init {
            client.subscribeWith().topicFilter(topic).qos(MqttQos.AT_LEAST_ONCE).send()
        }

        fun next(seconds: Long): Mqtt5Publish? = publishes.receive(seconds, TimeUnit.SECONDS).orElse(null)

        override fun close() {
            publishes.close()
            client.disconnect()
        }
    }

    private fun profile(version: MqttVersion, name: String, will: WillOptions, options: ConnectionOptions = ConnectionOptions()) =
        sampleProfile().copy(
            id = name,
            name = name,
            clientId = "$name-${System.nanoTime()}",
            version = version,
            security = SecurityMode.NONE,
            trust = null,
            identity = null,
            username = null,
            will = will,
            options = options.copy(autoReconnect = false),
        )

    private fun will(topic: String) =
        WillOptions(enabled = true, topic = topic, payload = "00 ff 7f", encoding = PayloadEncoding.HEX, qos = Qos.AT_LEAST_ONCE)

    @ParameterizedTest
    @EnumSource(MqttVersion::class)
    fun `a normal disconnect sends no Will and an abrupt loss sends the configured bytes`(version: MqttVersion) = runBlocking<Unit> {
        val topic = "will/${version.name.lowercase()}/status"
        TcpProxy(broker.host, broker.plainPort).use { proxy ->
            Observer(topic).use { observer ->
                Session(proxy.port, profile(version, "clean-${version.name}", will(topic))).use { s ->
                    s.connect()
                    s.disconnect()
                    assertNull(observer.next(2), "DISCONNECT suppresses the Will")

                    s.connect()
                    proxy.breakConnections()
                    val w = assertNotNull(observer.next(10), "an abrupt loss publishes the Will")
                    assertEquals(topic, w.topic.toString())
                    assertContentEquals(byteArrayOf(0, -1, 127), w.payloadAsBytes)
                }
            }
        }
    }

    @Test
    fun `a retained Will stays for later subscribers`() = runBlocking<Unit> {
        val topic = "will/retained/status"
        TcpProxy(broker.host, broker.plainPort).use { proxy ->
            Session(proxy.port, profile(MqttVersion.V5, "retained", will(topic).copy(retain = true))).use { s ->
                s.connect()
                proxy.breakConnections()
                withTimeout(20.seconds) { s.connections.state.first { it !is ConnectionState.Connected } }
            }
        }
        Observer(topic).use { late ->
            val w = assertNotNull(late.next(10))
            assertTrue(w.isRetain)
            assertContentEquals(byteArrayOf(0, -1, 127), w.payloadAsBytes)
        }
    }

    @Test
    fun `the MQTT 5 Will delay waits while the session lasts and not beyond its expiry`() = runBlocking<Unit> {
        TcpProxy(broker.host, broker.plainPort).use { proxy ->
            val delayed = "will/delay/session"
            Observer(delayed).use { observer ->
                val w = will(delayed).copy(properties = WillProperties(delaySeconds = 4))
                Session(proxy.port, profile(MqttVersion.V5, "delayed", w, ConnectionOptions(sessionExpirySeconds = 60))).use { s ->
                    s.connect()
                    proxy.breakConnections()
                    assertNull(observer.next(2), "the delay holds the Will back")
                    assertNotNull(observer.next(10), "then it is published")
                }
            }
            val bounded = "will/delay/expiry"
            Observer(bounded).use { observer ->
                val w = will(bounded).copy(properties = WillProperties(delaySeconds = 30))
                Session(proxy.port, profile(MqttVersion.V5, "bounded", w, ConnectionOptions(sessionExpirySeconds = 0))).use { s ->
                    s.connect()
                    proxy.breakConnections()
                    assertNotNull(observer.next(5), "a session that ends at once publishes the Will before its delay")
                }
            }
        }
    }
}
