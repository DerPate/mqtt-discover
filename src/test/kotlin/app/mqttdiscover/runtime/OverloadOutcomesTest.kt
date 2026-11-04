package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** §9: history eviction, ingress loss, payload rejection and topology limit are distinct outcomes. */
@OptIn(ExperimentalCoroutinesApi::class)
class OverloadOutcomesTest {
    private val lossAt = Instant.parse("2026-11-04T08:15:42Z")

    private class Rig(val ingress: IngressQueue, val owner: StateOwner, val bridge: UiBridge)

    private fun TestScope.rig(limits: RuntimeLimits): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val ingress = IngressQueue(limits) { lossAt }
        val owner = StateOwner(limits, ingress, d).also { it.start(backgroundScope) }
        return Rig(ingress, owner, UiBridge(owner, limits, LatencyRecorder(), memory = { null }))
    }

    private suspend fun TestScope.status(r: Rig): UiRevision {
        runCurrent()
        r.bridge.tickNow()
        return r.bridge.revisions.value
    }

    /** Names of the overload outcomes a revision reports. */
    private fun outcomes(rev: UiRevision): Set<String> = buildSet {
        val s = rev.status
        if (s.ingressLoss > 0) add("ingressLoss")
        if (s.countsIncompleteSince != null) add("countsIncomplete")
        if (s.payloadsRejected > 0) add("payloadsRejected")
        if (s.evicted > 0) add("evicted")
        if (s.latestPayloadsDropped > 0) add("latestPayloadsDropped")
        if (s.untrackedDeliveries > 0) add("untracked")
        if (!rev.inventoryComplete) add("inventoryIncomplete")
    }

    @Test
    fun `ingress loss shows only as loss and marks counts incomplete`() = runTest {
        val r = rig(RuntimeLimits(ingressMaxCount = 2))
        repeat(5) { r.ingress.offer(rec("t/$it")) }
        val rev = status(r)
        assertEquals(setOf("ingressLoss", "countsIncomplete"), outcomes(rev))
        assertEquals(3, rev.status.ingressLoss)
        assertEquals(lossAt, rev.status.countsIncompleteSince)
    }

    @Test
    fun `payload rejection shows only as rejection`() = runTest {
        val r = rig(RuntimeLimits(maxPayloadBytes = 10))
        r.ingress.offer(rec("t", payload = ByteArray(20)))
        val rev = status(r)
        assertEquals(setOf("payloadsRejected"), outcomes(rev))
        assertEquals(1, rev.status.payloadsRejected)
    }

    @Test
    fun `history eviction shows only as eviction`() = runTest {
        val r = rig(RuntimeLimits(historyMaxCount = 2))
        repeat(3) { r.ingress.offer(rec("t")) }
        val rev = status(r)
        assertEquals(setOf("evicted"), outcomes(rev))
        assertEquals(1, rev.status.evicted)
    }

    @Test
    fun `topology limit shows only as untracked deliveries and incomplete inventory`() = runTest {
        val r = rig(RuntimeLimits(topologyMaxTopics = 1))
        r.ingress.offer(rec("a"))
        r.ingress.offer(rec("b"))
        val rev = status(r)
        assertEquals(setOf("untracked", "inventoryIncomplete"), outcomes(rev))
        assertEquals(1, rev.status.untrackedDeliveries)
    }

    @Test
    fun `clear workspace resets the incomplete-count marker`() = runTest {
        val r = rig(RuntimeLimits(ingressMaxCount = 2))
        repeat(5) { r.ingress.offer(rec("t/$it")) }
        assertNotNull(status(r).status.countsIncompleteSince)
        r.owner.clearWorkspace()
        val rev = status(r)
        assertNull(rev.status.countsIncompleteSince)
        assertEquals(emptySet(), outcomes(rev))
    }
}
