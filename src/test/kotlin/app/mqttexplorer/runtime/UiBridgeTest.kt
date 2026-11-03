package app.mqttexplorer.runtime

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.RuntimeLimits
import app.mqttexplorer.diag.LatencyRecorder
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
        advanceTimeBy(1_001); runCurrent()
        assertEquals(4, r.bridge.revisions.value.revision)
        advanceTimeBy(1_000); runCurrent()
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
    fun `20_000 visible rows build in under 50 ms`() = runBlocking {
        val ingress = IngressQueue(RuntimeLimits(ingressMaxCount = 100_000))
        val owner = StateOwner(limits, ingress, kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1))
        val bridge = UiBridge(owner, limits, LatencyRecorder())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        owner.start(scope)
        try {
            val times = (0 until 4).map { round ->
                repeat(20_000) { ingress.offer(rec("flat-$it", "v$round")) }
                while (owner.processedCount < 20_000L * (round + 1)) delay(5)
                measureNanoTime { bridge.tickNow() }
            }
            assertEquals(20_000, bridge.revisions.value.rows.size)
            val warm = times.drop(3).single() / 1_000_000
            assertTrue(warm < 50, "warm revision build took $warm ms (all: ${times.map { it / 1_000_000 }})")
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UiBridgeMemoryTest {
    @Test
    fun `memory is sampled at most once per second`() = runTest {
        val limits = RuntimeLimits()
        val d = StandardTestDispatcher(testScheduler)
        val owner = StateOwner(limits, IngressQueue(limits), d).also { it.start(backgroundScope) }
        var samples = 0L
        val bridge = UiBridge(owner, limits, LatencyRecorder(), { testScheduler.currentTime * 1_000_000 }) { ++samples * 1_000_000 }
        bridge.start(backgroundScope)
        advanceTimeBy(2_001); runCurrent()
        assertEquals(8, bridge.revisions.value.revision)
        assertEquals(2L, samples)
        assertEquals(2_000_000L, bridge.revisions.value.status.residentBytes)
    }
}
