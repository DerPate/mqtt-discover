package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class MemoryGovernorTest {
    private class Rig(budget: Long, historyMaxCount: Int = 100_000) {
        val limits = RuntimeLimits(payloadBudgetBytes = budget, historyMaxCount = historyMaxCount)
        val ledger = PayloadLedger(budget)
        val index = TopicIndex(limits, ledger)
        val history = HistoryStore(limits, ledger)
        val governor = MemoryGovernor(ledger, history, index)

        fun ingest(r: MessageRecord): MessageRecord = governor.admit(r).also {
            index.apply(it)
            history.add(it)
        }
    }

    private fun big(topic: String, bytes: Int) = rec(topic, payload = ByteArray(bytes))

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
