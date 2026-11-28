package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SelectionBaseTest {
    private class Rig(val ingress: IngressQueue, val owner: StateOwner)

    private fun TestScope.rig(limits: RuntimeLimits = RuntimeLimits()): Rig {
        val ingress = IngressQueue(limits)
        return Rig(ingress, StateOwner(limits, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) })
    }

    private fun TestScope.send(r: Rig, vararg records: MessageRecord) {
        records.forEach(r.ingress::offer)
        runCurrent()
    }

    private suspend fun Rig.snap() = owner.withState { selectionSnapshot() }!!

    private suspend fun Rig.compareHolds() = owner.withState { ledger.countHeldBy(Holder.COMPARE) }

    @Test
    fun `predecessor is the next older history entry`() = runTest {
        val r = rig()
        val (r1, r2, r3) = listOf(rec("t", "1"), rec("t", "2"), rec("t", "3"))
        send(r, r1, r2, r3)
        r.owner.select("t")
        runCurrent()
        assertSame(r2, r.snap().compareWith)
        assertEquals(r2.receiveId, r.snap().previousReceiveId)
        r.owner.pin(r2.receiveId)
        runCurrent()
        assertSame(r1, r.snap().compareWith)
        r.owner.pin(r1.receiveId)
        runCurrent()
        assertNull(r.snap().compareWith)
        assertNull(r.snap().previousReceiveId)
    }

    @Test
    fun `base replaces the predecessor and survives eviction`() = runTest {
        val r = rig(RuntimeLimits(historyMaxCount = 2))
        val r1 = rec("t", "1")
        val r2 = rec("t", "2")
        send(r, r1, r2)
        r.owner.select("t")
        r.owner.setBase(r1.receiveId)
        runCurrent()
        val s = r.snap()
        assertEquals(BaseEntry(r1.receiveId, r1.receivedAt, 1, stillInHistory = true), s.base)
        assertSame(r1, s.compareWith)
        assertNull(s.previousReceiveId)
        send(r, rec("t", "3"), rec("t", "4"))
        val after = r.snap()
        assertFalse(after.base!!.stillInHistory)
        assertSame(r1, after.compareWith)
        assertEquals(1, r.compareHolds())
    }

    @Test
    fun `base can be the shown entry`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        send(r, r1)
        r.owner.select("t")
        r.owner.setBase(r1.receiveId)
        runCurrent()
        assertSame(r1, r.snap().shown)
        assertSame(r1, r.snap().compareWith)
    }

    @Test
    fun `compareRevision changes when base or shown changes and not otherwise`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        val r2 = rec("t", "2")
        send(r, r1, r2)
        r.owner.select("t")
        runCurrent()
        val a = r.snap().compareRevision
        assertEquals(a, r.snap().compareRevision)
        r.owner.setBase(r1.receiveId)
        runCurrent()
        val b = r.snap().compareRevision
        assertNotEquals(a, b)
        r.owner.clearBase()
        runCurrent()
        val c = r.snap().compareRevision
        assertNotEquals(b, c)
        send(r, rec("t", "3"))
        assertNotEquals(c, r.snap().compareRevision)
    }

    @Test
    fun `select of another path, clear and resetFor release the base`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        send(r, r1, rec("u", "1"))
        r.owner.select("t")
        r.owner.setBase(r1.receiveId)
        runCurrent()
        assertEquals(1, r.compareHolds())
        r.owner.select("u")
        runCurrent()
        assertNull(r.snap().base)
        assertEquals(0, r.compareHolds())

        r.owner.select("t")
        r.owner.setBase(r1.receiveId)
        runCurrent()
        r.owner.clearWorkspace()
        runCurrent()
        assertEquals(0, r.compareHolds())

        val r2 = rec("t", "2")
        send(r, r2)
        r.owner.select("t")
        r.owner.setBase(r2.receiveId)
        runCurrent()
        assertTrue(r.compareHolds() == 1)
        r.owner.resetFor(Generation(2))
        runCurrent()
        assertEquals(0, r.compareHolds())
    }
}
