package app.mqttdiscover.publisher

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BackoffPolicy
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.PublishOutcome
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PublishServiceTest {
    @TempDir
    lateinit var dir: Path
    private val pki by lazy { TestPki(dir) }
    private val broker = FakeBroker()
    private val names = mapOf("1" to "prod-eu", "2" to "staging")

    private fun profile(id: String, version: MqttVersion = MqttVersion.V5): EnvironmentProfile {
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        return sampleProfile(id = id, name = names.getValue(id), identity = IdentityReference.PemFiles(f.cert, f.key))
            .copy(trust = TrustConfig.CaFile(pki.caPem), version = version)
    }

    private class Rig(val manager: ConnectionManager, val service: PublishService)

    private fun TestScope.rig(serializer: kotlinx.coroutines.CoroutineDispatcher = StandardTestDispatcher(testScheduler)): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val m = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = d)
        return Rig(m, PublishService(m, this, profileName = { names[it] }, serializer = serializer))
    }

    private fun draft(
        profileId: String = "1",
        text: String = "hello",
        qos: Qos = Qos.AT_LEAST_ONCE,
        retain: Boolean = false,
        props: DraftProperties = DraftProperties(),
    ) = PublisherDraft(1, profileId, "t/1", DraftPayload.Text(text, TextFormat.TEXT), qos, retain, props)

    private fun TestScope.connected(version: MqttVersion = MqttVersion.V5): Rig {
        val r = rig()
        r.manager.connect(profile("1", version))
        advanceUntilIdle()
        return r
    }

    private fun Rig.status() = service.operations.value.first().status

    @Test
    fun `sending line`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        val started = assertIs<SendResult.Started>(r.service.send(draft(), MqttVersion.V5))
        assertEquals("Sending 5 bytes to t/1 on prod-eu…", started.op.text())
        advanceUntilIdle()
        assertEquals(OperationStatus.Sending, r.status())
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertIs<OperationStatus.Done>(r.status())
    }

    @Test
    fun `done lines per QoS`() = runTest {
        val r = connected()
        r.service.send(draft(qos = Qos.AT_MOST_ONCE), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(
            OperationStatus.Done("Published to t/1 on prod-eu: handed to the connection (QoS 0 has no acknowledgment)."),
            r.status(),
        )
        r.service.send(draft(qos = Qos.AT_LEAST_ONCE), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(OperationStatus.Done("Published to t/1 on prod-eu: PUBACK Success (0x00)."), r.status())
        r.service.send(draft(qos = Qos.EXACTLY_ONCE), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(OperationStatus.Done("Published to t/1 on prod-eu: PUBREC Success (0x00)."), r.status())
        assertEquals(3, r.service.operations.value.size)
    }

    @Test
    fun `empty retained done line`() = runTest {
        val r = connected()
        r.service.send(draft(text = "", retain = true), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(
            OperationStatus.Done(
                "Empty retained message published to t/1 on prod-eu: PUBACK Success (0x00). This clears the retained value on this exact topic.",
            ),
            r.status(),
        )
        assertEquals(0, broker.last.published.single().payload.size)
    }

    @Test
    fun `refused line`() = runTest {
        val r = connected()
        broker.publishResponder = { PublishOutcome.Refused("Not authorized (0x87)") }
        r.service.send(draft(), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(OperationStatus.Failed("Refused by prod-eu: Not authorized (0x87)."), r.status())
    }

    @Test
    fun `generation change after send is unknown and nothing reaches the new environment`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        r.service.send(draft(), MqttVersion.V5)
        advanceUntilIdle()
        val old = broker.last
        r.manager.switchTo(profile("2"))
        advanceUntilIdle()
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(
            OperationStatus.Unknown(
                "Outcome unknown: the connection to prod-eu closed while sending. The message was not resent to staging.",
            ),
            r.status(),
        )
        assertEquals(1, old.published.size)
        assertTrue(broker.last !== old)
        assertEquals(0, broker.last.published.size)
    }

    @Test
    fun `not connected line`() = runTest {
        val r = rig()
        assertEquals(SendResult.Blocked("Not connected to prod-eu."), r.service.send(draft(), MqttVersion.V5))
        assertTrue(r.service.operations.value.isEmpty())
    }

    @Test
    fun `wrong environment line`() = runTest {
        val r = connected()
        assertEquals(
            SendResult.Blocked("Not sent: staging is no longer the active environment."),
            r.service.send(draft(profileId = "2"), MqttVersion.V5),
        )
        assertEquals(0, broker.last.published.size)
    }

    @Test
    fun `backpressure line`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        repeat(8) { assertIs<SendResult.Started>(r.service.send(draft(), MqttVersion.V5)) }
        advanceUntilIdle()
        assertEquals(
            SendResult.Blocked("Wait for earlier messages to finish sending (8 in progress)."),
            r.service.send(draft(), MqttVersion.V5),
        )
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertIs<SendResult.Started>(r.service.send(draft(), MqttVersion.V5))
    }

    @Test
    fun `keeps the last 20 operations, newest first`() = runTest {
        val r = connected()
        repeat(25) {
            r.service.send(draft(text = "m$it"), MqttVersion.V5)
            advanceUntilIdle()
        }
        advanceUntilIdle()
        val ops = r.service.operations.value
        assertEquals(20, ops.size)
        assertTrue(ops.first().id > ops.last().id)
    }

    @Test
    fun `mqtt 3 never receives properties`() = runTest {
        val r = connected(MqttVersion.V3_1_1)
        r.service.send(draft(), MqttVersion.V3_1_1)
        advanceUntilIdle()
        assertNull(broker.last.published.single().properties)
        val v5 = connected()
        v5.service.send(draft(props = DraftProperties(userProperties = listOf(UserProperty("a", "1")))), MqttVersion.V5)
        advanceUntilIdle()
        assertEquals(listOf(UserProperty("a", "1")), broker.last.published.single().properties!!.userProperties)
    }

    @Test
    fun `draft is serialized off the caller thread`() = runTest {
        val pool = Executors.newSingleThreadExecutor { Thread(it, "publish-serializer") }.asCoroutineDispatcher()
        try {
            val r = rig(serializer = pool)
            r.manager.connect(profile("1"))
            advanceUntilIdle()
            r.service.send(draft(), MqttVersion.V5)
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { r.service.operations.first { ops -> ops.firstOrNull()?.status is OperationStatus.Done } }
            }
            assertTrue(broker.last.publishThreads.single().startsWith("publish-serializer"), broker.last.publishThreads.toString())
        } finally {
            pool.close()
        }
    }
}
