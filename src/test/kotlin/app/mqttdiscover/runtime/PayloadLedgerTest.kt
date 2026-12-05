package app.mqttdiscover.runtime

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.runtime.Holder.DRAFT
import app.mqttdiscover.runtime.Holder.HISTORY
import app.mqttdiscover.runtime.Holder.LATEST
import app.mqttdiscover.runtime.Holder.PINNED
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PayloadLedgerTest {
    private val l = PayloadLedger(1_000)
    private val p100 = Payload.takeOwnership(ByteArray(100))
    private val p40 = Payload.takeOwnership(ByteArray(40))

    @Test
    fun `failed property admission restores the first payload hold`() {
        val budget = AppResourceBudget(RuntimeLimits(payloadBudgetBytes = 120))
        val ledger = PayloadLedger(120, budget)
        val record = rec(payload = ByteArray(100), props = heavyProps(chars = 20))
        assertFalse(ledger.tryRetainRecord(record, HISTORY))
        assertEquals(0L, budget.used(ResourceKind.STORAGE_BYTES))
        assertEquals(0L, ledger.usedBytes)
        assertTrue(ledger.tryRetain(p100, LATEST))
        assertTrue(ledger.tryRetain(p100, PINNED))
        assertEquals(100L, budget.used(ResourceKind.STORAGE_BYTES))
        ledger.releaseAll(LATEST)
        assertEquals(100L, budget.used(ResourceKind.STORAGE_BYTES))
        ledger.releaseAll(PINNED)
        assertEquals(0L, budget.used(ResourceKind.STORAGE_BYTES))
    }

    @Test
    fun `shared payload is counted once`() {
        l.retain(p100, HISTORY)
        l.retain(p100, LATEST)
        assertEquals(100, l.usedBytes)
        l.release(p100, HISTORY)
        assertEquals(100, l.usedBytes)
        l.release(p100, LATEST)
        assertEquals(0, l.usedBytes)
    }

    @Test
    fun `equal content in different payloads is counted twice`() {
        l.retain(p100, HISTORY)
        l.retain(Payload.takeOwnership(ByteArray(100)), HISTORY)
        assertEquals(200, l.usedBytes)
    }

    @Test
    fun `same holder can hold a payload several times`() {
        l.retain(p100, HISTORY)
        l.retain(p100, HISTORY)
        l.release(p100, HISTORY)
        assertEquals(100, l.usedBytes)
        l.release(p100, HISTORY)
        assertEquals(0, l.usedBytes)
    }

    @Test
    fun `bytes held only by one holder`() {
        l.retain(p100, PINNED)
        l.retain(p100, HISTORY)
        l.retain(p40, PINNED)
        assertEquals(40, l.bytesHeldOnlyBy(PINNED))
        l.release(p100, HISTORY)
        assertEquals(140, l.bytesHeldOnlyBy(PINNED))
        assertEquals(0, l.bytesHeldOnlyBy(DRAFT))
    }

    @Test
    fun `release all of one holder keeps the others`() {
        l.retain(p100, LATEST)
        l.retain(p100, PINNED)
        l.retain(p40, LATEST)
        l.retain(p40, LATEST)
        l.releaseAll(LATEST)
        assertEquals(100, l.usedBytes)
        assertEquals(100, l.bytesHeldOnlyBy(PINNED))
    }

    @Test
    fun `sole-holder count follows retain, release and releaseAll`() {
        val l = PayloadLedger(1_000)
        val a = app.mqttdiscover.core.Payload.takeOwnership(ByteArray(10))
        val b = app.mqttdiscover.core.Payload.takeOwnership(ByteArray(20))
        l.retain(a, Holder.HISTORY)
        l.retain(b, Holder.HISTORY)
        l.retain(b, Holder.LATEST)
        kotlin.test.assertEquals(1, l.countHeldOnlyBy(Holder.HISTORY))
        kotlin.test.assertTrue(l.isHeldOnlyBy(a, Holder.HISTORY))
        kotlin.test.assertFalse(l.isHeldOnlyBy(b, Holder.HISTORY))
        l.release(b, Holder.LATEST)
        kotlin.test.assertEquals(2, l.countHeldOnlyBy(Holder.HISTORY))
        l.retain(a, Holder.PINNED)
        kotlin.test.assertEquals(1, l.countHeldOnlyBy(Holder.HISTORY))
        l.releaseAll(Holder.HISTORY)
        kotlin.test.assertEquals(0, l.countHeldOnlyBy(Holder.HISTORY))
        kotlin.test.assertEquals(1, l.countHeldOnlyBy(Holder.PINNED))
        l.release(a, Holder.PINNED)
        kotlin.test.assertEquals(0, l.countHeldOnlyBy(Holder.PINNED))
        kotlin.test.assertEquals(0, l.usedBytes)
    }

    @Test
    fun `metadata shared by several holders counts once and is released by the last one`() {
        val l = PayloadLedger(1_000)
        val props = Any()
        l.retainMetadata(props, 300, Holder.HISTORY)
        l.retainMetadata(props, 300, Holder.LATEST)
        l.retainMetadata(props, 300, Holder.PINNED)
        assertEquals(300, l.usedBytes)
        l.releaseMetadata(props, Holder.HISTORY)
        l.releaseMetadata(props, Holder.LATEST)
        assertEquals(300, l.usedBytes)
        assertTrue(l.isHeldOnlyBy(props, Holder.PINNED))
        l.releaseMetadata(props, Holder.PINNED)
        assertEquals(0, l.usedBytes)
    }

    @Test
    fun `independent metadata and payloads add up`() {
        val l = PayloadLedger(1_000)
        val p = Payload.takeOwnership(ByteArray(100))
        val a = Any()
        val b = Any()
        l.retain(p, Holder.HISTORY)
        l.retainMetadata(a, 50, Holder.HISTORY)
        l.retainMetadata(b, 50, Holder.HISTORY)
        assertEquals(200, l.usedBytes)
        assertEquals(3, l.countHeldOnlyBy(Holder.HISTORY))
        l.releaseAll(Holder.HISTORY)
        assertEquals(0, l.usedBytes)
    }
}
