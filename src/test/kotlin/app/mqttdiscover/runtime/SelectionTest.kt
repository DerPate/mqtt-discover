package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SelectionTest {
    private class Rig(val ingress: IngressQueue, val owner: StateOwner)

    private fun TestScope.rig(limits: RuntimeLimits = RuntimeLimits()): Rig {
        val ingress = IngressQueue(limits)
        return Rig(ingress, StateOwner(limits, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) })
    }

    private fun TestScope.send(r: Rig, vararg records: app.mqttdiscover.core.MessageRecord) {
        records.forEach(r.ingress::offer)
        runCurrent()
    }

    private suspend fun Rig.snap() = owner.withState { selectionSnapshot() }

    @Test
    fun `following latest updates shown record and revision`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        val r2 = rec("t", "2")
        send(r, r1)
        r.owner.select("t")
        runCurrent()
        val s1 = r.snap()!!
        assertSame(r1, s1.shown)
        assertFalse(s1.pinned)
        assertEquals(s1.selectionRevision, r.snap()!!.selectionRevision)
        send(r, r2)
        val s2 = r.snap()!!
        assertSame(r2, s2.shown)
        assertTrue(s2.selectionRevision > s1.selectionRevision)
        assertEquals(listOf(r2.receiveId, r1.receiveId), s2.history.map { it.receiveId })
        assertEquals(r1.receivedAt, s2.historyOldestAt)
        assertEquals(HistoryEntry(r2.receiveId, r2.receivedAt, 1, false), s2.history[0])
    }

    @Test
    fun `pinning keeps shown stable while newer messages arrive and counts them`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        val r2 = rec("t", "2")
        send(r, r1, r2)
        r.owner.select("t")
        r.owner.pin(r1.receiveId)
        runCurrent()
        val s1 = r.snap()!!
        assertSame(r1, s1.shown)
        assertTrue(s1.pinned && s1.pinnedStillInHistory)
        assertEquals(1, s1.newerSincePinned)
        send(r, rec("t", "3"), rec("t", "4"), rec("other", "x"))
        val s2 = r.snap()!!
        assertSame(r1, s2.shown)
        assertEquals(3, s2.newerSincePinned)
        assertEquals(s1.selectionRevision, s2.selectionRevision)
        r.owner.followLatest()
        runCurrent()
        val s3 = r.snap()!!
        assertFalse(s3.pinned)
        assertEquals("4", s3.shown!!.payload!!.decodeUtf8())
        assertTrue(s3.selectionRevision > s2.selectionRevision)
    }

    @Test
    fun `pinned record evicted from history stays shown with pinnedStillInHistory=false`() = runTest {
        val r = rig(RuntimeLimits(historyMaxCount = 2))
        val r1 = rec("t", "11111")
        send(r, r1)
        r.owner.select("t")
        r.owner.pin(r1.receiveId)
        runCurrent()
        send(r, rec("t", "2"), rec("t", "3"))
        val s = r.snap()!!
        assertSame(r1, s.shown)
        assertFalse(s.pinnedStillInHistory)
        assertEquals(7, r.owner.withState { ledger.usedBytes })
    }

    @Test
    fun `selecting another topic unpins and releases the PINNED hold`() = runTest {
        val r = rig(RuntimeLimits(historyMaxCount = 2))
        val r1 = rec("t", "11111")
        send(r, r1)
        r.owner.select("t")
        r.owner.pin(r1.receiveId)
        runCurrent()
        send(r, rec("t", "2"), rec("u", "3"))
        assertEquals(7, r.owner.withState { ledger.usedBytes })
        r.owner.select("u")
        runCurrent()
        assertEquals(2, r.owner.withState { ledger.usedBytes })
        val s = r.snap()!!
        assertEquals("u", s.path)
        assertFalse(s.pinned)
    }

    @Test
    fun `structural node selection has no shown record`() = runTest {
        val r = rig()
        send(r, rec("a/b", "1"), rec("a/c", "2"))
        r.owner.select("a")
        runCurrent()
        val s = r.snap()!!
        assertNull(s.shown)
        assertTrue(s.isStructural)
        assertEquals(2, s.descendantTopics)
        assertEquals(2, s.messages)
        assertEquals(emptyList(), s.history)
    }

    @Test
    fun `workspace reset clears selection`() = runTest {
        val r = rig()
        val r1 = rec("t", "1")
        send(r, r1)
        r.owner.select("t")
        r.owner.pin(r1.receiveId)
        runCurrent()
        r.owner.clearWorkspace()
        runCurrent()
        assertNull(r.snap())
        assertEquals(0, r.owner.withState { ledger.usedBytes })
        send(r, rec("t", "2"))
        r.owner.select("t")
        runCurrent()
        r.owner.resetFor(Generation(2))
        runCurrent()
        assertNull(r.snap())
    }

    @Test
    fun `bridge revision carries the selection`() = runTest {
        val r = rig()
        val bridge = UiBridge(r.owner, RuntimeLimits(), app.mqttdiscover.diag.LatencyRecorder(), { 0L }) { null }
        send(r, rec("t", "1"))
        r.owner.select("t")
        runCurrent()
        bridge.tickNow()
        assertEquals("t", bridge.revisions.value.selection!!.path)
    }
}
