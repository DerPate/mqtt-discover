package app.mqttexplorer.runtime

import app.mqttexplorer.core.Payload
import app.mqttexplorer.runtime.Holder.DRAFT
import app.mqttexplorer.runtime.Holder.HISTORY
import app.mqttexplorer.runtime.Holder.LATEST
import app.mqttexplorer.runtime.Holder.PINNED
import kotlin.test.Test
import kotlin.test.assertEquals

class PayloadLedgerTest {
    private val l = PayloadLedger(1_000)
    private val p100 = Payload.takeOwnership(ByteArray(100))
    private val p40 = Payload.takeOwnership(ByteArray(40))

    @Test
    fun `shared payload is counted once`() {
        l.retain(p100, HISTORY); l.retain(p100, LATEST)
        assertEquals(100, l.usedBytes)
        l.release(p100, HISTORY)
        assertEquals(100, l.usedBytes)
        l.release(p100, LATEST)
        assertEquals(0, l.usedBytes)
    }

    @Test
    fun `equal content in different payloads is counted twice`() {
        l.retain(p100, HISTORY); l.retain(Payload.takeOwnership(ByteArray(100)), HISTORY)
        assertEquals(200, l.usedBytes)
    }

    @Test
    fun `same holder can hold a payload several times`() {
        l.retain(p100, HISTORY); l.retain(p100, HISTORY); l.release(p100, HISTORY)
        assertEquals(100, l.usedBytes)
        l.release(p100, HISTORY)
        assertEquals(0, l.usedBytes)
    }

    @Test
    fun `bytes held only by one holder`() {
        l.retain(p100, PINNED); l.retain(p100, HISTORY); l.retain(p40, PINNED)
        assertEquals(40, l.bytesHeldOnlyBy(PINNED))
        l.release(p100, HISTORY)
        assertEquals(140, l.bytesHeldOnlyBy(PINNED))
        assertEquals(0, l.bytesHeldOnlyBy(DRAFT))
    }

    @Test
    fun `release all of one holder keeps the others`() {
        l.retain(p100, LATEST); l.retain(p100, PINNED); l.retain(p40, LATEST); l.retain(p40, LATEST)
        l.releaseAll(LATEST)
        assertEquals(100, l.usedBytes)
        assertEquals(100, l.bytesHeldOnlyBy(PINNED))
    }
}
