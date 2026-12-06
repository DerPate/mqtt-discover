package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.diag.LatencyStage
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
class StateOwnerTest {
    private val limits = RuntimeLimits()

    private fun TestScope.owner(ingress: IngressQueue, latency: LatencyRecorder? = null) =
        StateOwner(limits, ingress, StandardTestDispatcher(testScheduler), latency).also { it.start(backgroundScope) }

    @Test
    fun `drains in batches of at most 2000 and yields between batches`() = runTest {
        val ingress = IngressQueue(limits)
        repeat(5_000) { ingress.offer(rec("t/$it")) }
        val o = owner(ingress)
        val seenMidway = async { o.withState { index.exactTopicCount } }
        runCurrent()
        val seen = seenMidway.await()
        assertTrue(seen < 5_000 && seen % 2_000 == 0, "withState must run between batches, saw $seen")
        assertEquals(5_000, o.withState { index.exactTopicCount })
        assertEquals(3, o.batches)
        assertEquals(5_000, o.processedCount)
    }

    @Test
    fun `an untracked delivery never costs memory admission`() = runTest {
        val small = RuntimeLimits(topologyMaxTopics = 1, payloadBudgetBytes = 1_000)
        val ingress = IngressQueue(small)
        val o = StateOwner(small, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) }
        ingress.offer(rec("kept", payload = ByteArray(800)))
        ingress.offer(rec("kept", payload = ByteArray(100)))
        ingress.offer(rec("untracked", payload = ByteArray(900)))
        runCurrent()
        o.withState {
            assertEquals(2, history.count)
            assertEquals(0, history.evicted)
            assertEquals(0, governor.latestPayloadsDropped)
            assertEquals(0, governor.payloadsRejected)
            assertEquals(1, index.untrackedDeliveries)
        }
    }

    @Test
    fun `untracked ancestor does not evict history or exceed payload budget`() = runTest {
        val small = RuntimeLimits(topologyMaxTopics = 1, payloadBudgetBytes = 10)
        val ingress = IngressQueue(small)
        val o = StateOwner(small, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) }
        ingress.offer(rec("a/b", payload = ByteArray(10)))
        ingress.offer(rec("a", payload = ByteArray(10)))
        runCurrent()
        o.withState {
            assertEquals(1, history.count)
            assertEquals(0, history.evicted)
            assertTrue(ledger.usedBytes <= 10, "used ${ledger.usedBytes}")
            assertEquals(1, index.exactTopicCount)
            assertEquals(1, index.untrackedDeliveries)
        }
    }

    @Test
    fun `records from an old generation are ignored`() = runTest {
        val ingress = IngressQueue(limits)
        val o = owner(ingress)
        o.resetFor(Generation(2))
        runCurrent()
        ingress.offer(rec("old", generation = Generation(1)))
        ingress.offer(rec("new", generation = Generation(2)))
        runCurrent()
        o.withState {
            assertNull(index.find("old"))
            assertEquals(1, index.exactTopicCount)
            assertEquals(Generation(2), generation)
        }
    }

    @Test
    fun `resetFor clears index and ingress, keeps expansion`() = runTest {
        val ingress = IngressQueue(limits)
        val o = owner(ingress)
        ingress.offer(rec("a/b"))
        o.setExpanded("a", true)
        runCurrent()
        o.resetFor(Generation(2))
        ingress.offer(rec("queued-before-reset-was-applied", generation = Generation(1)))
        runCurrent()
        o.withState {
            assertEquals(0, index.exactTopicCount)
            assertEquals(setOf("a"), expanded)
        }
        assertEquals(0, ingress.counters.snapshot().queuedCount)
    }

    @Test
    fun `clearWorkspace keeps generation and expansion`() = runTest {
        val ingress = IngressQueue(limits)
        val o = owner(ingress)
        o.resetFor(Generation(3))
        ingress.offer(rec("a/b", generation = Generation(3)))
        o.setExpanded("a", true)
        runCurrent()
        o.clearWorkspace()
        runCurrent()
        o.withState {
            assertEquals(0, index.exactTopicCount)
            assertEquals(Generation(3), generation)
            assertEquals(setOf("a"), expanded)
        }
        o.collapseAll()
        runCurrent()
        assertTrue(o.withState { expanded.isEmpty() })
    }

    @Test
    fun `callback thread never touches TopicIndex`() = runBlocking {
        val ingress = IngressQueue(limits)
        val ctx = newSingleThreadContext("state-owner")
        val threads = Collections.synchronizedSet(HashSet<String>())
        val latency = LatencyRecorder()
        val o = StateOwner(limits, ingress, ctx, latency)
        o.onApply = { threads += Thread.currentThread().name }
        val job = kotlinx.coroutines.CoroutineScope(ctx).also { o.start(it) }
        thread(name = "mqtt-callback") { repeat(1_000) { ingress.offer(rec("t/$it")) } }.join()
        withTimeout(5.seconds) { while (o.processedCount < 1_000) kotlinx.coroutines.delay(10) }
        assertTrue(threads.isNotEmpty() && threads.all { it.startsWith("state-owner") }, threads.toString())
        assertEquals(1_000, latency.snapshot().getValue(LatencyStage.CALLBACK_TO_PROCESSED).count)
        job.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        ctx.close()
    }
}
