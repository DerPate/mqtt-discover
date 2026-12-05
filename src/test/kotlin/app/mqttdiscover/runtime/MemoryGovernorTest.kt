package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MemoryGovernorTest {
    private class Rig(budget: Long, historyMaxCount: Int = 100_000, shared: AppResourceBudget? = null, onPressure: (Long) -> Unit = {}) {
        val limits = RuntimeLimits(payloadBudgetBytes = budget, historyMaxCount = historyMaxCount)
        val ledger = PayloadLedger(budget, shared ?: AppResourceBudget(limits))
        val index = TopicIndex(limits, ledger)
        val history = HistoryStore(limits, ledger)
        val governor = MemoryGovernor(ledger, history, index, onPressure)

        /** As StateOwner.apply: index and history take over the governor's admission hold. */
        fun ingest(r: MessageRecord): MessageRecord = governor.admit(r).also {
            index.apply(it)
            history.add(it)
            ledger.releaseRecord(it, Holder.ADMISSION)
        }
    }

    private fun big(topic: String, bytes: Int) = rec(topic, payload = ByteArray(bytes))

    @Test
    fun `a full application envelope asks other workspaces to reclaim and declines without touching them`() {
        val shared = AppResourceBudget(RuntimeLimits(payloadBudgetBytes = 30_000_000))
        val requests = mutableListOf<Long>()
        val a = Rig(30_000_000, shared = shared)
        val b = Rig(30_000_000, shared = shared) { requests += it }
        a.ingest(big("a", 25_000_000))
        val declined = b.ingest(big("b", 10_000_000))
        assertNull(declined.payload)
        assertEquals(1, b.governor.payloadsRejected)
        assertEquals(listOf(5_000_000L), requests)
        assertEquals(25_000_000, a.ledger.usedBytes)

        a.governor.reclaim(requests.single())
        assertEquals(0, a.ledger.usedBytes)
        assertNotNull(a.index.find("a")!!.latest)
        assertNotNull(b.ingest(big("b", 10_000_000)).payload)
        assertEquals(10_000_000, shared.used(ResourceKind.STORAGE_BYTES))
    }

    @Test
    fun `reclaim keeps pinned and draft holds`() {
        val g = Rig(30_000_000)
        val pinned = g.ingest(big("p", 10_000_000))
        g.ledger.retainRecord(pinned, Holder.PINNED)
        g.ingest(big("q", 10_000_000))
        g.governor.reclaim(30_000_000)
        assertEquals(10_000_000, g.ledger.usedBytes)
        assertNotNull(pinned.payload)
    }

    @Test
    fun `a user hold that cannot fit is refused without any accounting change`() {
        val shared = AppResourceBudget(RuntimeLimits(payloadBudgetBytes = 20_000_000))
        val g = Rig(20_000_000, shared = shared)
        val draft = Payload.takeOwnership(ByteArray(15_000_000))
        assertTrue(g.governor.hold(draft, draft.size.toLong(), Holder.DRAFT))
        val formatted = Payload.takeOwnership(ByteArray(10_000_000))
        assertFalse(g.governor.hold(formatted, formatted.size.toLong(), Holder.FORMATTED))
        assertEquals(15_000_000, g.ledger.usedBytes)
        assertEquals(15_000_000, shared.used(ResourceKind.STORAGE_BYTES))
        assertTrue(g.governor.hold(draft, draft.size.toLong(), Holder.COMPARE), "an already held object adds nothing")
    }

    @Test
    fun `a full history envelope displaces this workspace's oldest entry, never another's`() {
        val shared = AppResourceBudget(RuntimeLimits(historyMaxCount = 2))
        val a = Rig(1_000_000, shared = shared)
        val b = Rig(1_000_000, shared = shared)
        a.ingest(rec("a", "1"))
        a.ingest(rec("a", "2"))
        b.ingest(rec("b", "1"))
        assertEquals(2, a.history.count)
        assertEquals(0, b.history.count)
        assertEquals(1, b.history.evicted)
        a.ingest(rec("a", "3"))
        assertEquals(listOf("3", "2"), a.history.forTopic("a").map { it.payload!!.copyBytes().decodeToString() })
        a.history.clear()
        assertEquals(0, shared.used(ResourceKind.HISTORY_COUNT))
    }

    @Test
    fun `governor evicts unpinned history before rejecting a 25 MB payload`() {
        val g = Rig(60_000_000)
        repeat(5) { g.ingest(big("t", 10_000_000)) }
        assertEquals(50_000_000, g.ledger.usedBytes)
        val r = big("big", 25_000_000)
        val admitted = g.ingest(r)
        assertSame(r, admitted)
        assertEquals(2, g.history.evicted)
        assertEquals(0, g.governor.payloadsRejected)
        assertEquals(0, g.governor.latestPayloadsDropped)
        assertEquals(55_000_000, g.ledger.usedBytes)
        assertNotNull(g.index.find("big")!!.latest!!.payload)
    }

    @Test
    fun `governor drops least-recently-active latest payloads before rejecting, keeping metadata`() {
        val g = Rig(24_000_001, historyMaxCount = 1)
        for (t in listOf("a", "b", "c")) g.ingest(big(t, 8_000_000))
        g.ingest(rec("a", "x")) // a is now the most recently active topic: b, c, a
        assertEquals(16_000_001, g.ledger.usedBytes)
        g.ingest(big("d", 9_000_000))
        assertEquals(1, g.governor.latestPayloadsDropped)
        assertEquals(4, g.history.evicted) // all by the count cap; x (a's latest too) frees nothing, so pressure skipped it
        assertEquals(listOf("d"), listOf("a", "b", "c", "d").filter { g.history.forTopic(it).isNotEmpty() })
        val b = g.index.find("b")!!
        assertNull(b.latest!!.payload)
        assertEquals(8_000_000, b.latest!!.payloadSize)
        assertEquals(1, b.messageCount)
        assertEquals(PreviewText.NotRetained, PreviewText.of(b.latest, g.limits))
        assertNotNull(g.index.find("c")!!.latest!!.payload)
        assertNotNull(g.index.find("d")!!.latest!!.payload)
        assertEquals(0, g.governor.payloadsRejected)
        assertEquals(17_000_001, g.ledger.usedBytes)
    }

    @Test
    fun `governor rejects when pinned and draft bytes alone exceed budget`() {
        val g = Rig(30_000_000)
        g.ledger.retain(Payload.takeOwnership(ByteArray(15_000_000)), Holder.PINNED)
        g.ledger.retain(Payload.takeOwnership(ByteArray(10_000_000)), Holder.DRAFT)
        val admitted = g.ingest(big("t", 10_000_000))
        assertNull(admitted.payload)
        assertEquals(10_000_000, admitted.payloadSize)
        assertEquals(1, g.governor.payloadsRejected)
        assertEquals(25_000_000, g.ledger.usedBytes)
        assertEquals(PreviewText.NotRetained, PreviewText.of(g.index.find("t")!!.latest, g.limits))
        assertEquals(1, g.history.count)
    }

    @Test
    fun `memory pressure never evicts history that frees no bytes`() {
        val g = Rig(1_200)
        for (t in listOf("a", "b", "c")) g.ingest(big(t, 400))
        g.ingest(big("d", 400))
        assertEquals(1, g.governor.latestPayloadsDropped)
        assertEquals(1, g.history.evicted) // a's entry, once dropping a's latest made history its only holder
        assertEquals(listOf("b", "c", "d"), listOf("a", "b", "c", "d").filter { g.history.forTopic(it).isNotEmpty() })
        assertEquals(1_200, g.ledger.usedBytes)
    }

    @Test
    fun `reset restarts drop and reject counters`() {
        val g = Rig(10)
        g.ingest(big("t", 20))
        g.governor.resetCounters()
        assertEquals(0, g.governor.payloadsRejected)
    }
}
