package app.mqttdiscover.workspace

import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppResourceBudgetTest {
    @Test
    fun parallelReservationsNeverExceedOneProcessBudget() {
        val budget = AppResourceBudget(RuntimeLimits())
        val start = CountDownLatch(1)
        val reserved = CountDownLatch(4)
        val release = CountDownLatch(1)
        val workers = (1..4).map { workspace ->
            thread {
                start.await()
                val claims = List(8) { budget.tryReserve(WorkspaceId("$workspace"), ResourceKind.STORAGE_BYTES, 32L * 1024 * 1024) }
                reserved.countDown()
                release.await()
                claims.filterNotNull().forEach {
                    it.close()
                    it.close()
                }
            }
        }
        try {
            start.countDown()
            reserved.await()
            val peakReservedBytes = budget.used(ResourceKind.STORAGE_BYTES)
            assertTrue(peakReservedBytes <= 536_870_912L)
            assertEquals(536_870_912L, peakReservedBytes)
        } finally {
            release.countDown()
            workers.forEach { it.join() }
        }
        assertEquals(0L, budget.used(ResourceKind.STORAGE_BYTES))
    }

    @Test
    fun `every resource has an independent process limit`() {
        val budget = AppResourceBudget(RuntimeLimits())
        val a = WorkspaceId("a")
        val b = WorkspaceId("b")
        val limits = mapOf(
            ResourceKind.STORAGE_BYTES to 536_870_912L,
            ResourceKind.INGRESS_BYTES to 134_217_728L,
            ResourceKind.INGRESS_COUNT to 200_000L,
            ResourceKind.HISTORY_COUNT to 100_000L,
            ResourceKind.EXACT_TOPICS to 100_000L,
            ResourceKind.STRUCTURE_BYTES to 67_108_864L,
            ResourceKind.TRANSIENT_BYTES to 134_217_728L,
        )
        val claims = limits.map { (kind, cap) ->
            assertNull(budget.tryReserve(a, kind, cap + 1))
            assertNotNull(budget.tryReserve(a, kind, cap)).also { assertNull(budget.tryReserve(b, kind, 1)) }
        }
        claims.forEach { it.close() }
        limits.keys.forEach { assertEquals(0L, budget.used(it)) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a canceled waiter and worker return transient space and leave two job slots available`() = runTest {
        val budget = AppResourceBudget(RuntimeLimits())
        val complete = CompletableDeferred<Unit>()
        val started = mutableListOf<Int>()
        val jobs = (1..4).map { i ->
            launch {
                budget.withHeavyWork {
                    val lease = assertNotNull(budget.tryReserve(WorkspaceId("$i"), ResourceKind.TRANSIENT_BYTES, 10))
                    lease.use {
                        started += i
                        complete.await()
                    }
                }
            }
        }
        runCurrent()
        assertEquals(listOf(1, 2), started)
        assertEquals(20L, budget.used(ResourceKind.TRANSIENT_BYTES))
        jobs[2].cancelAndJoin()
        jobs[0].cancelAndJoin()
        runCurrent()
        assertEquals(listOf(1, 2, 4), started)
        complete.complete(Unit)
        jobs.forEach { it.join() }
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }
}
