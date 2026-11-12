package app.mqttdiscover.publisher

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RetainedClearServiceTest {
    @TempDir
    lateinit var dir: Path
    private val pki by lazy { TestPki(dir) }
    private val broker = FakeBroker()
    private val names = mapOf("1" to "prod-eu", "2" to "staging")
    private val factory = DraftFactory(RuntimeLimits())

    private fun profile(id: String): EnvironmentProfile {
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        return sampleProfile(id = id, name = names.getValue(id), identity = IdentityReference.PemFiles(f.cert, f.key))
            .copy(trust = TrustConfig.CaFile(pki.caPem))
    }

    private class Rig(val manager: ConnectionManager, val service: RetainedClearService)

    private fun TestScope.connected(): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val m = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = d)
        val s = RetainedClearService(m, this, factory, { names[it] }, dispatcher = d)
        m.connect(profile("1"))
        advanceUntilIdle()
        return Rig(m, s)
    }

    private fun Rig.finished() = assertIs<ClearBatch.Finished>(service.batch.value)

    private fun topics(n: Int) = (1..n).map { "t/$it" }

    @Test
    fun `sends one zero-byte retained QoS 1 publish per topic`() = runTest {
        val r = connected()
        assertTrue(r.service.start(assertNotNull(r.service.captureTarget()), listOf("a", "b", "c")))
        advanceUntilIdle()
        val sent = broker.last.published
        assertEquals(listOf("a", "b", "c"), sent.map { it.topic })
        val expected = DraftValidator.toRequest(factory.retainedClear("a", "1"), MqttVersion.V5)
        sent.forEach {
            assertEquals(0, it.payload.size)
            assertTrue(it.retain)
            assertEquals(Qos.AT_LEAST_ONCE, it.qos)
            assertEquals(expected.properties, it.properties)
        }
        assertEquals(3, r.finished().sent)
        assertEquals("Sent empty retained messages to 3 topics on prod-eu", r.finished().text())
    }

    @Test
    fun `never more than 8 outstanding`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        r.service.start(r.service.captureTarget()!!, topics(20))
        advanceUntilIdle()
        assertEquals(8, broker.last.published.size)
        assertEquals("Clearing retained: 0 of 20…", r.service.batch.value!!.text())
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(20, broker.last.published.size)
        assertEquals(20, r.finished().sent)
    }

    @Test
    fun `refused topics keep their reason`() = runTest {
        val r = connected()
        broker.publishResponder =
            {
                if (it.topic ==
                    "b"
                ) {
                    PublishOutcome.Refused("Not authorized (0x87)")
                } else {
                    PublishOutcome.Acknowledged("PUBACK Success (0x00)")
                }
            }
        r.service.start(r.service.captureTarget()!!, listOf("a", "b", "c"))
        advanceUntilIdle()
        assertEquals(listOf("b" to "Not authorized (0x87)"), r.finished().refused)
        assertEquals("Sent empty retained messages to 2 topics on prod-eu; 1 refused (Not authorized (0x87))", r.finished().text())
        assertEquals(listOf("b"), r.finished().leftovers)
    }

    @Test
    fun `success-range reason codes count as sent`() = runTest {
        val r = connected()
        broker.publishResponder = { PublishOutcome.Acknowledged("PUBACK No matching subscribers (0x10)") }
        r.service.start(r.service.captureTarget()!!, listOf("a"))
        advanceUntilIdle()
        assertEquals(1, r.finished().sent)
        assertEquals("Sent empty retained messages to 1 topic on prod-eu", r.finished().text())
    }

    @Test
    fun `reconnect mid-batch sends nothing on the new connection`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        val target = r.service.captureTarget()!!
        r.service.start(target, topics(20))
        advanceUntilIdle()
        val old = broker.last
        old.loseConnection()
        advanceUntilIdle()
        val reconnected = broker.last
        assertTrue(reconnected !== old)
        assertEquals(target.generation, reconnected.generation)
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        val f = r.finished()
        assertEquals(0, reconnected.published.size)
        assertEquals(12, f.notSent.size)
        assertEquals(20, f.sent + f.refused.size + f.unknown.size + f.notSent.size)
        assertTrue(f.text().endsWith("; 12 not sent"), f.text())
    }

    @Test
    fun `environment switch while held keeps the rest away from the new environment`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        r.service.start(r.service.captureTarget()!!, topics(10))
        advanceUntilIdle()
        val old = broker.last
        r.manager.switchTo(profile("2"))
        advanceUntilIdle()
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(broker.last !== old)
        assertEquals(0, broker.last.published.size)
        assertEquals(8, old.published.size)
        assertEquals(2, r.finished().notSent.size)
    }

    @Test
    fun `stop marks the rest not sent`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        r.service.start(r.service.captureTarget()!!, topics(20))
        advanceUntilIdle()
        r.service.stop()
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        val f = r.finished()
        assertTrue(f.stopped)
        assertEquals(8, f.sent)
        assertEquals(12, f.notSent.size)
        assertEquals("Sent empty retained messages to 8 topics on prod-eu; 12 not sent (stopped)", f.text())
    }

    @Test
    fun `only one batch at a time`() = runTest {
        val r = connected()
        broker.publishGate = CompletableDeferred()
        val t = r.service.captureTarget()!!
        assertTrue(r.service.start(t, topics(3)))
        runCurrent()
        assertFalse(r.service.start(t, topics(3)))
        broker.publishGate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.service.start(t, topics(3)))
    }

    @Test
    fun `stale target is refused`() = runTest {
        val r = connected()
        val t = r.service.captureTarget()!!
        r.manager.switchTo(profile("2"))
        advanceUntilIdle()
        assertFalse(r.service.isCurrent(t))
        assertFalse(r.service.start(t, topics(3)))
        assertNull(r.service.batch.value)
    }

    @Test
    fun `captureTarget is null when not connected`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val m = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = d)
        assertNull(RetainedClearService(m, this, factory, { names[it] }, dispatcher = d).captureTarget())
    }

    @Test
    fun `leftovers keep the original order and dismiss clears the result`() = runTest {
        val r = connected()
        broker.publishResponder = {
            if (it.topic == "t/3" ||
                it.topic == "t/1"
            ) {
                PublishOutcome.Refused("Not authorized (0x87)")
            } else {
                PublishOutcome.Acknowledged("PUBACK Success (0x00)")
            }
        }
        r.service.start(r.service.captureTarget()!!, topics(4))
        advanceUntilIdle()
        assertEquals(listOf("t/1", "t/3"), r.finished().leftovers)
        r.service.dismiss()
        assertNull(r.service.batch.value)
    }

    @Test
    fun `an unexpected throw still finishes the batch`() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        val m = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = d)
        val errors = mutableListOf<Throwable>()
        val isolated = CoroutineScope(coroutineContext + SupervisorJob() + CoroutineExceptionHandler { _, e -> errors += e })
        val s = RetainedClearService(m, isolated, factory, { names[it] }, dispatcher = d)
        m.connect(profile("1"))
        advanceUntilIdle()
        broker.publishResponder = { if (it.topic == "t/2") error("boom") else PublishOutcome.Acknowledged("PUBACK Success (0x00)") }
        s.start(s.captureTarget()!!, topics(5))
        advanceUntilIdle()
        val f = assertIs<ClearBatch.Finished>(s.batch.value)
        assertEquals(5, f.sent + f.refused.size + f.unknown.size + f.notSent.size)
        assertEquals(listOf("boom"), errors.map { it.message })
    }

    @Test
    fun `running text`() = runTest {
        val t = connected().service.captureTarget()!!
        assertEquals("Clearing retained: 120 of 400…", ClearBatch.Running(t, 400, 120).text())
        assertEquals("Clearing retained: 1,200 of 4,000…", ClearBatch.Running(t, 4_000, 1_200).text())
    }
}
