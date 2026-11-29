package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HistoryStoreTest {
    private val limits = RuntimeLimits(historyMaxCount = 3)
    private val ledger = PayloadLedger(limits.payloadBudgetBytes)
    private val h = HistoryStore(limits, ledger)

    @Test
    fun `history evicts oldest by count and keeps cumulative counters`() {
        val index = TopicIndex(limits, ledger)
        val all = (1..5).map { rec("t", "v$it") }
        all.forEach {
            index.apply(it)
            h.add(it)
        }
        assertEquals(3, h.count)
        assertEquals(2, h.evicted)
        assertEquals(5, index.find("t")!!.messageCount)
        assertEquals(all.drop(2).reversed(), h.forTopic("t"))
        assertEquals(all[2].receivedAt, h.oldestAt)
        assertEquals(6, h.bytes)
        // v1 and v2 are gone from history and v5 is also the latest: v3, v4, v5 remain.
        assertEquals(6, ledger.usedBytes)
    }

    @Test
    fun `recordsUnder excludes prefix siblings and is oldest first`() {
        val store = HistoryStore(RuntimeLimits(), ledger)
        val ab = rec("a/b", "1")
        val abc = rec("a/b/c", "2")
        val sibling = rec("a/bc", "3")
        listOf(ab, sibling, abc).forEach(store::add)
        assertEquals(listOf(ab, abc), store.recordsUnder("a/b"))
    }

    @Test
    fun `per-topic history is newest first and shares instances`() {
        val r1 = rec("a", "1")
        val r2 = rec("b", "2")
        val r3 = rec("a", "3")
        listOf(r1, r2, r3).forEach(h::add)
        val a = h.forTopic("a")
        assertEquals(2, a.size)
        assertSame(r3, a[0])
        assertSame(r1, a[1])
        assertSame(r2, h.forTopic("b").single())
        assertEquals(emptyList(), h.forTopic("c"))
    }

    @Test
    fun `pinned record survives eviction and stays counted`() {
        val r1 = rec("a", "11")
        val r2 = rec("a", "222")
        h.add(r1)
        h.add(r2)
        h.pin(r1)
        assertTrue(h.evictOldestFreeing())
        assertFalse(h.evictOldestFreeing())
        assertEquals(1, h.count)
        assertEquals(2, h.bytes)
        assertSame(r1, h.forTopic("a").single())
        assertEquals(2, ledger.usedBytes)
        assertEquals(1, h.evicted)
    }

    @Test
    fun `count cap evicts the oldest record even when pinned`() {
        val r1 = rec("a", "1")
        h.add(r1)
        h.pin(r1)
        repeat(3) { h.add(rec("a", "x")) }
        assertEquals(3, h.count)
        assertFalse(h.forTopic("a").any { it === r1 })
        assertFalse(h.contains(r1))
    }

    @Test
    fun `rejected record keeps metadata and costs no payload bytes`() {
        h.add(rec("a", payload = null, size = 30_000_000))
        assertEquals(1, h.count)
        assertEquals(0, h.bytes)
        assertEquals(0, ledger.usedBytes)
    }

    @Test
    fun `clear releases every history hold and restarts the eviction counter`() {
        repeat(5) { h.add(rec("a", "x")) }
        h.clear()
        assertEquals(0, h.count)
        assertEquals(0, h.bytes)
        assertEquals(0, h.evicted)
        assertNull(h.oldestAt)
        assertEquals(0, ledger.usedBytes)
    }
}
