package app.mqttdiscover.mqtt

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.ConnectionOptions
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import app.mqttdiscover.tls.TlsMaterialLoader
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Persistent sessions against HiveMQ CE (design §3.7, D35). The broker resends a retained message for every
 * SUBSCRIBE, so a retained message that does not arrive again after a resume shows that no SUBSCRIBE was sent.
 */
@Tag("integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PersistentSessionIT {
    private val broker = HiveMqTlsBroker(TestPki(Files.createTempDirectory("pki")))

    @BeforeAll fun start() {
        broker.start()
    }

    @AfterAll fun stop() {
        broker.stop()
    }

    private class Rig : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val connections = ConnectionManager(HiveMqConnectionFactory(), TlsMaterialLoader(), SessionSecrets(), scope)
        val subs = SubscriptionManager(connections, scope)
        val inbox = Channel<MessageRecord>(Channel.UNLIMITED)

        init {
            connections.addMessageSink { inbox.trySend(it) }
        }

        suspend fun connect(p: EnvironmentProfile): ConnectionState.Connected {
            connections.connect(p)
            val state = withTimeout(20.seconds) { connections.state.first { it is ConnectionState.Connected } }
            withTimeout(20.seconds) {
                subs.subscriptions.first { list -> list.isNotEmpty() && list.all { it.status is SubscriptionStatus.Active } }
            }
            return state as ConnectionState.Connected
        }

        suspend fun disconnect() {
            connections.disconnect()
            withTimeout(20.seconds) { connections.state.first { it is ConnectionState.Disconnected } }
        }

        suspend fun next(): String = withTimeout(20.seconds) { inbox.receive() }.text()

        suspend fun quiet(): MessageRecord? = withTimeoutOrNull(1_500.milliseconds) { inbox.receive() }

        override fun close() {
            runBlocking { connections.close() }
            scope.cancel()
        }
    }

    private fun profile(version: MqttVersion, name: String, options: ConnectionOptions) = sampleProfile().copy(
        id = name,
        name = name,
        host = broker.host,
        port = broker.plainPort,
        clientId = "$name-${System.nanoTime()}",
        version = version,
        security = SecurityMode.NONE,
        trust = null,
        identity = null,
        username = null,
        options = options,
    )

    private fun publish(topic: String, text: String, retain: Boolean = false) = broker.helperClient().use { h ->
        h.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).retain(retain).payload(text.toByteArray()).send()
    }

    private fun persistent(version: MqttVersion, expiry: Long = 300) = if (version ==
        MqttVersion.V5
    ) {
        ConnectionOptions(cleanStart = false, sessionExpirySeconds = expiry)
    } else {
        ConnectionOptions(cleanSession = false)
    }

    @ParameterizedTest
    @EnumSource(MqttVersion::class)
    fun `a resumed session delivers what was queued offline and is not subscribed again`(version: MqttVersion) = runBlocking<Unit> {
        val prefix = "ps-${version.name.lowercase()}"
        publish("$prefix/retained", "kept", retain = true)
        Rig().use { rig ->
            val p = profile(version, prefix, persistent(version))
            rig.subs.load(listOf(SubscriptionSpec("$prefix/#", Qos.AT_LEAST_ONCE)))
            assertEquals(false, rig.connect(p).sessionPresent)
            assertEquals("$prefix/retained=kept", rig.next())
            rig.disconnect()

            publish("$prefix/offline", "queued")
            assertEquals(true, rig.connect(p).sessionPresent)
            assertEquals("$prefix/offline=queued", rig.next())
            assertNull(rig.quiet(), "the unchanged filter was not subscribed again, so the retained message stays away")
        }
    }

    @ParameterizedTest
    @EnumSource(MqttVersion::class)
    fun `a fresh session does not receive the offline queue`(version: MqttVersion) = runBlocking<Unit> {
        val prefix = "fresh-${version.name.lowercase()}"
        publish("$prefix/retained", "kept", retain = true)
        Rig().use { rig ->
            val p = profile(version, prefix, ConnectionOptions())
            rig.subs.load(listOf(SubscriptionSpec("$prefix/#", Qos.AT_LEAST_ONCE)))
            rig.connect(p)
            assertEquals("$prefix/retained=kept", rig.next())
            rig.disconnect()

            publish("$prefix/offline", "lost")
            assertEquals(false, rig.connect(p).sessionPresent)
            assertEquals("$prefix/retained=kept", rig.next(), "a fresh session subscribes again")
            assertNull(rig.quiet())
        }
    }

    @Test
    fun `an expired session is established again in full`() = runBlocking<Unit> {
        val prefix = "expiry"
        publish("$prefix/retained", "kept", retain = true)
        Rig().use { rig ->
            val p = profile(MqttVersion.V5, prefix, persistent(MqttVersion.V5, expiry = 1))
            rig.subs.load(listOf(SubscriptionSpec("$prefix/#", Qos.AT_LEAST_ONCE)))
            rig.connect(p)
            assertEquals("$prefix/retained=kept", rig.next())
            rig.disconnect()
            delay(3.seconds)

            assertEquals(false, rig.connect(p).sessionPresent)
            assertEquals("$prefix/retained=kept", rig.next(), "the broker forgot the session, so the filter was subscribed again")
        }
    }
}

private fun MessageRecord.text() = "$topic=${payload!!.copyBytes().decodeToString()}"
