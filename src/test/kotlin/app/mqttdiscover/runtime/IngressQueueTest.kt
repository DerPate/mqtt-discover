package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceId
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class IngressQueueTest {
    private fun IngressQueue.drainAll() = mutableListOf<MessageRecord>().also { drainTo(it, Int.MAX_VALUE) }

    @Test
    fun `a second workspace cannot use the first workspace queue's reservations`() {
        val limits = RuntimeLimits(ingressMaxCount = 1, ingressMaxBytes = 1_000)
        val budget = AppResourceBudget(limits)
        val a = IngressQueue(limits, budget, WorkspaceId("a"))
        val b = IngressQueue(limits, budget, WorkspaceId("b"))
        a.offer(rec())
        b.offer(rec())
        assertEquals(1, b.counters.snapshot().droppedCount)
        assertEquals(a.counters.snapshot().queuedBytes, budget.used(ResourceKind.INGRESS_BYTES))
        assertEquals(1, a.drainAll().size)
        assertEquals(0L, budget.used(ResourceKind.INGRESS_COUNT))
        b.offer(rec())
        assertEquals(1L, b.counters.snapshot().queuedCount)
        b.clear()
        assertEquals(0L, budget.used(ResourceKind.INGRESS_BYTES))
        assertEquals(0L, budget.used(ResourceKind.INGRESS_COUNT))
    }

    @Test
    fun `drops oldest when count is exceeded and counts the loss`() {
        val q = IngressQueue(RuntimeLimits(ingressMaxCount = 3))
        (1L..5L).forEach { q.offer(rec(id = it)) }
        assertEquals(listOf(3L, 4L, 5L), q.drainAll().map { it.receiveId })
        assertEquals(2, q.counters.snapshot().droppedCount)
    }

    @Test
    fun `old-environment records pushed out by a newer environment are not counted as loss`() {
        val q = IngressQueue(RuntimeLimits(ingressMaxCount = 2))
        q.offer(rec(id = 1, generation = Generation(1)))
        q.offer(rec(id = 2, generation = Generation(1)))
        q.offer(rec(id = 3, generation = Generation(2)))
        q.offer(rec(id = 4, generation = Generation(2)))
        assertEquals(listOf(3L, 4L), q.drainAll().map { it.receiveId })
        val c = q.counters.snapshot()
        assertEquals(0, c.droppedCount)
        assertNull(c.lossSince)
    }

    @Test
    fun `drops oldest when bytes are exceeded`() {
        val one = rec(topic = "t", payload = ByteArray(100))
        val q = IngressQueue(RuntimeLimits(ingressMaxBytes = 2 * IngressQueue.estimatedBytes(one)))
        (1L..3L).forEach { q.offer(rec(topic = "t", payload = ByteArray(100), id = it)) }
        assertEquals(listOf(2L, 3L), q.drainAll().map { it.receiveId })
        val c = q.counters.snapshot()
        assertEquals(1, c.droppedCount)
        assertEquals(IngressQueue.estimatedBytes(one), c.droppedBytes)
        assertEquals(0, c.queuedCount)
        assertEquals(0, c.queuedBytes)
    }

    @Test
    fun `payload above the maximum is kept as metadata only`() {
        val q = IngressQueue(RuntimeLimits(maxPayloadBytes = 10))
        q.offer(rec(payload = ByteArray(11)))
        val r = q.drainAll().single()
        assertNull(r.payload)
        assertEquals(11, r.payloadSize)
        assertEquals(1, q.counters.snapshot().payloadsRejected)
    }

    @Test
    fun `awaitNonEmpty resumes after offer from another thread`() = runBlocking {
        val q = IngressQueue(RuntimeLimits())
        val waiter = async { q.awaitNonEmpty() }
        thread {
            Thread.sleep(50)
            q.offer(rec())
        }
        withTimeout(5.seconds) { waiter.await() }
        assertEquals(1, q.drainAll().size)
    }

    @Test
    fun `concurrent offers from 4 threads lose nothing within limits`() {
        val q = IngressQueue(RuntimeLimits(ingressMaxCount = 1_000_000, ingressMaxBytes = Long.MAX_VALUE))
        (1..4).map { thread { repeat(50_000) { q.offer(rec()) } } }.forEach { it.join() }
        assertEquals(200_000, q.drainAll().size)
        assertEquals(0, q.counters.snapshot().droppedCount)
    }

    @Test
    fun `clear empties the queue and its byte count`() {
        val q = IngressQueue(RuntimeLimits())
        q.offer(rec())
        q.clear()
        assertEquals(0, q.drainAll().size)
        assertEquals(0, q.counters.snapshot().queuedBytes)
    }

    @Test
    fun `properties count toward the ingress byte bound`() {
        val q = IngressQueue(RuntimeLimits(ingressMaxBytes = 200_000))
        q.offer(rec(id = 1, text = "", props = heavyProps(chars = 60_000)))
        q.offer(rec(id = 2, text = "", props = heavyProps(chars = 60_000)))
        val snap = q.counters.snapshot()
        assertEquals(1, snap.droppedCount)
        assertTrue(snap.queuedBytes <= 200_000, "queued ${snap.queuedBytes}")
        assertEquals(listOf(2L), q.drainAll().map { it.receiveId })
    }

    @Test
    fun `a single record above the byte bound is dropped as ingress loss`() {
        val q = IngressQueue(RuntimeLimits(ingressMaxBytes = 100_000))
        q.offer(rec(id = 1))
        q.offer(rec(id = 2, text = "", props = heavyProps(bytes = 200_000)))
        val snap = q.counters.snapshot()
        assertEquals(1, snap.droppedCount)
        assertTrue(snap.queuedBytes <= 100_000)
        assertTrue(snap.lossSince != null)
        assertEquals(listOf(1L), q.drainAll().map { it.receiveId })
    }
}
