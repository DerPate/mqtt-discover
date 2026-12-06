package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.testing.PerfBudget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UiBridgeTest {
    private val limits = RuntimeLimits()

    private class Rig(val ingress: IngressQueue, val owner: StateOwner, val bridge: UiBridge)

    private fun TestScope.rig(): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val ingress = IngressQueue(limits)
        val owner = StateOwner(limits, ingress, d).also { it.start(backgroundScope) }
        val bridge = UiBridge(owner, limits, LatencyRecorder()) { testScheduler.currentTime * 1_000_000 }
        bridge.start(backgroundScope)
        return Rig(ingress, owner, bridge)
    }

    private fun TestScope.tick() {
        advanceTimeBy(limits.flushIntervalMs)
        runCurrent()
    }

    private val Rig.rows get() = bridge.revisions.value.rows

    @Test
    fun `ticks every flush interval under continuous traffic`() = runTest {
        val r = rig()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            var i = 0
            while (true) {
                r.ingress.offer(rec("t/${i++ % 7}"))
                delay(10)
            }
        }
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(4, r.bridge.revisions.value.revision)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(8, r.bridge.revisions.value.revision)
        assertEquals(200L, r.bridge.revisions.value.totalMessages)
    }

    @Test
    fun `flush interval above 1000 ms is rejected`() {
        assertFailsWith<IllegalArgumentException> { RuntimeLimits(flushIntervalMs = 1001) }
    }

    @Test
    fun `unchanged rows are the same instance across revisions`() = runTest {
        val r = rig()
        r.ingress.offer(rec("a"))
        r.ingress.offer(rec("b"))
        tick()
        val a1 = r.rows.single { it.path == "a" }
        val b1 = r.rows.single { it.path == "b" }
        r.ingress.offer(rec("b", "changed"))
        tick()
        assertSame(a1, r.rows.single { it.path == "a" })
        assertNotSame(b1, r.rows.single { it.path == "b" })
        assertEquals(PreviewText.Text("changed"), r.rows.single { it.path == "b" }.preview)
    }

    @Test
    fun `collapsed descendants produce no rows but update ancestor counts`() = runTest {
        val r = rig()
        r.ingress.offer(rec("fleet/truck-001/gps"))
        r.ingress.offer(rec("fleet/truck-002/gps"))
        tick()
        assertEquals(listOf("fleet"), r.rows.map { it.path })
        assertEquals(2, r.rows.single().descendantTopics)
        r.owner.setExpanded("fleet", true)
        r.ingress.offer(rec("fleet/truck-003/gps"))
        tick()
        assertEquals(listOf("fleet", "fleet/truck-001", "fleet/truck-002", "fleet/truck-003"), r.rows.map { it.path })
        assertEquals(3L, r.rows.first().messages)
        assertTrue(r.rows.first().expanded)
        assertEquals(listOf(1, 2, 2, 2), r.rows.map { it.depth })
    }

    @Test
    fun `children sort case-insensitively and numerically by digit runs`() = runTest {
        val r = rig()
        listOf("truck-10", "truck-2", "Truck-1", "alpha", "/x").forEach { r.ingress.offer(rec(it)) }
        tick()
        assertEquals(listOf("", "alpha", "Truck-1", "truck-2", "truck-10"), r.rows.map { it.segment })
    }

    @Test
    fun `revision from previous generation is never emitted after reset`() = runTest {
        val r = rig()
        r.ingress.offer(rec("old/topic", generation = Generation(1)))
        tick()
        r.owner.resetFor(Generation(2))
        r.ingress.offer(rec("old/late", generation = Generation(1)))
        tick()
        val rev = r.bridge.revisions.value
        assertEquals(Generation(2), rev.generation)
        assertEquals(emptyList(), rev.rows)
        assertEquals(0, rev.totalTopics)
    }

    @Test
    fun `ages use monotonic nanos`() = runTest {
        val r = rig()
        r.ingress.offer(rec("a", nanos = 12_345))
        tick()
        assertEquals(12_345, r.rows.single().lastActivityNanos)
    }

    @Test
    fun `status counters report processed, queue and loss separately`() = runTest {
        val r = rig()
        repeat(3) { r.ingress.offer(rec("s/$it")) }
        tick()
        val s = r.bridge.revisions.value.status
        assertEquals(3, s.processed)
        assertEquals(0, s.ingressLoss)
        assertEquals(0, s.evicted)
    }

    @Test
    fun `status carries history, eviction, drop and memory rejection counts`() = runTest {
        val small = RuntimeLimits(historyMaxCount = 2, payloadBudgetBytes = 100)
        val d = StandardTestDispatcher(testScheduler)
        val ingress = IngressQueue(small)
        val owner = StateOwner(small, ingress, d).also { it.start(backgroundScope) }
        val bridge = UiBridge(owner, small, LatencyRecorder(), { testScheduler.currentTime * 1_000_000 }) { null }
        bridge.start(backgroundScope)
        repeat(3) { ingress.offer(rec("h/$it", "abc")) }
        ingress.offer(rec("too-big", payload = ByteArray(200)))
        advanceTimeBy(small.flushIntervalMs)
        runCurrent()
        val s = bridge.revisions.value.status
        assertEquals(2, s.historyCount)
        assertEquals(3, s.historyBytes)
        assertEquals(2, s.evicted)
        assertEquals(1, s.payloadsRejected)
        assertTrue(s.oldestHistoryAt != null)
        owner.clearWorkspace()
        advanceTimeBy(small.flushIntervalMs)
        runCurrent()
        val c = bridge.revisions.value.status
        assertEquals(0, c.historyCount)
        assertEquals(0, c.evicted)
        assertEquals(0, c.payloadsRejected)
        assertEquals(0, owner.withState { ledger.usedBytes })
    }

    @Test
    fun `20_000 new top-level topics in one burst build in under 50 ms`() = runBlocking {
        val ingress = IngressQueue(RuntimeLimits(ingressMaxCount = 100_000))
        val owner = StateOwner(limits, ingress, kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1))
        val bridge = UiBridge(owner, limits, LatencyRecorder())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        owner.start(scope)
        suspend fun burst(prefix: String, expectedProcessed: Long): Long {
            repeat(20_000) { ingress.offer(rec("$prefix-$it", "v")) }
            while (owner.processedCount < expectedProcessed) delay(5)
            return measureNanoTime { bridge.tickNow() } / 1_000_000
        }
        try {
            // Warm-up on a different namespace so JIT is hot but the measured burst still needs a fresh sort.
            repeat(3) { burst("warm$it", 20_000L * (it + 1)) }
            owner.clearWorkspace()
            bridge.tickNow()
            val ms = burst("flat", 20_000) // the clear restarted processedCount
            assertEquals(20_000, bridge.revisions.value.rows.size)
            val budget = PerfBudget.current
            assertTrue(ms < budget.ms(50), "first build with 20,000 new topics took $ms ms, budget ${budget.describe(50)}")
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        }
    }

    @Test
    fun `clear workspace and environment switch restart the counters`() = runTest {
        val small = RuntimeLimits(ingressMaxCount = 2, maxPayloadBytes = 10)
        val d = StandardTestDispatcher(testScheduler)
        val ingress = IngressQueue(small)
        val owner = StateOwner(small, ingress, d).also { it.start(backgroundScope) }
        val bridge = UiBridge(owner, small, LatencyRecorder(), { testScheduler.currentTime * 1_000_000 }) { null }
        bridge.start(backgroundScope)
        fun load() {
            repeat(5) { ingress.offer(rec("t/$it")) }
            ingress.offer(rec("big", payload = ByteArray(50)))
            advanceTimeBy(small.flushIntervalMs)
            runCurrent()
            val s = bridge.revisions.value.status
            assertTrue(s.processed > 0 && s.ingressLoss > 0 && s.payloadsRejected > 0, "$s")
        }
        for (reset in listOf({ owner.clearWorkspace() }, { owner.resetFor(Generation(2)) })) {
            load()
            reset()
            advanceTimeBy(small.flushIntervalMs)
            runCurrent()
            val s = bridge.revisions.value.status
            assertEquals(0, s.processed)
            assertEquals(0, s.ingressLoss)
            assertEquals(0, s.payloadsRejected)
            assertEquals(0.0, s.receivedPerSecond, 1e-9)
            if (bridge.revisions.value.generation == Generation(2)) break
            owner.resetFor(Generation(1))
            runCurrent()
        }
    }

    @Test
    fun `a revision built earlier never replaces a newer one`() = runTest {
        val r = rig()
        val caller = ManualDispatcher()
        val scope = kotlinx.coroutines.CoroutineScope(caller)
        scope.launch { r.bridge.tickNow() }
        caller.runNewest()
        runCurrent()
        scope.launch { r.bridge.tickNow() }
        caller.runNewest()
        runCurrent()
        // Both builds are done (revisions 1 and 2); their callers now resume in reverse order.
        caller.runAllNewestFirst()
        assertEquals(2, r.bridge.revisions.value.revision)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UiBridgeMemoryTest {
    @Test
    fun `every revision carries the app's latest memory reading`() = runTest {
        val limits = RuntimeLimits()
        val d = StandardTestDispatcher(testScheduler)
        val owner = StateOwner(limits, IngressQueue(limits), d).also { it.start(backgroundScope) }
        var latest: Long? = null
        val bridge = UiBridge(owner, limits, LatencyRecorder(), { testScheduler.currentTime * 1_000_000 }) { latest }
        bridge.start(backgroundScope)
        advanceTimeBy(251)
        runCurrent()
        assertNull(bridge.revisions.value.status.residentBytes, "no reading yet")
        latest = 2_000_000
        advanceTimeBy(250)
        runCurrent()
        assertEquals(2, bridge.revisions.value.revision)
        assertEquals(2_000_000L, bridge.revisions.value.status.residentBytes)
    }
}

private class ManualDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
    private val tasks = ArrayDeque<Runnable>()
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
        tasks.addLast(block)
    }
    fun runNewest() = tasks.removeLast().run()
    fun runAllNewestFirst() {
        while (tasks.isNotEmpty()) tasks.removeLast().run()
    }
}
