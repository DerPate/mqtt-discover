package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Structural topic budget (D25): new paths are preflighted, never partially created. */
@OptIn(ExperimentalCoroutinesApi::class)
class TopologyCapacityTest {
    private fun index(budget: Long = 67_108_864, topics: Int = 100_000) =
        TopicIndex(RuntimeLimits(topologyBudgetBytes = budget, topologyMaxTopics = topics))

    @Test
    fun `default structural budget is 64 MiB`() {
        assertEquals(67_108_864, RuntimeLimits().topologyBudgetBytes)
    }

    @Test
    fun `a deep slash topic over the budget is rejected before any node exists`() {
        val idx = index(budget = 1_000_000)
        val topic = "/".repeat(4_095)
        assertEquals(TopicAdmission.STRUCTURE_LIMIT, idx.admission(topic))
        assertFalse(idx.wouldTrack(topic))
        assertEquals(ApplyResult.UNTRACKED, idx.apply(rec(topic)))
        assertTrue(idx.root.children.isEmpty())
        assertEquals(0, idx.structuralBytes)
        assertEquals(0, idx.root.messageCount)
        assertEquals(1, idx.untrackedDeliveries)
        assertFalse(idx.inventoryComplete)
        assertTrue(idx.structureLimitReached)
    }

    @Test
    fun `the longest legal slash topic is preflighted without allocating its tree`() {
        val idx = index()
        val topic = "/".repeat(65_534)
        assertEquals(TopicAdmission.STRUCTURE_LIMIT, idx.admission(topic))
        assertEquals(ApplyResult.UNTRACKED, idx.apply(rec(topic)))
        assertTrue(idx.root.children.isEmpty())
        assertEquals(0, idx.structuralBytes)
    }

    @Test
    fun `a deep topic inside the budget is tracked and accounted`() {
        val idx = index()
        val topic = "a/".repeat(50) + "x"
        assertEquals(ApplyResult.NEW_TOPIC, idx.apply(rec(topic)))
        assertTrue(idx.structuralBytes > 2L * topic.length * 50 / 2, "bytes ${idx.structuralBytes}")
        assertTrue(idx.structuralBytes <= 67_108_864)
    }

    @Test
    fun `existing topics keep updating at capacity`() {
        val probe = index()
        probe.apply(rec("a/b"))
        val idx = index(budget = probe.structuralBytes)
        assertEquals(ApplyResult.NEW_TOPIC, idx.apply(rec("a/b")))
        assertEquals(TopicAdmission.STRUCTURE_LIMIT, idx.admission("a/c"))
        assertEquals(ApplyResult.UNTRACKED, idx.apply(rec("a/c")))
        assertEquals(ApplyResult.UPDATED, idx.apply(rec("a/b")))
        assertEquals(1, idx.find("a")!!.children.size)
    }

    @Test
    fun `shared ancestors are paid for once`() {
        val idx = index()
        idx.apply(rec("plant/line-1/temp"))
        val first = idx.structuralBytes
        idx.apply(rec("plant/line-1/rpm"))
        assertTrue(idx.structuralBytes - first < first / 2, "second topic cost ${idx.structuralBytes - first} of $first")
    }

    @Test
    fun `multibyte levels count at least two bytes per char`() {
        val idx = index()
        val seg = "🚀".repeat(1_000)
        idx.apply(rec(seg))
        assertTrue(idx.structuralBytes >= 4L * seg.length, "bytes ${idx.structuralBytes}")
    }

    @Test
    fun `clear releases structural accounting`() {
        val idx = index(budget = 1_000_000)
        idx.apply(rec("a/b/c"))
        idx.apply(rec("/".repeat(4_095)))
        idx.clear()
        assertEquals(0, idx.structuralBytes)
        assertFalse(idx.structureLimitReached)
    }

    @Test
    fun `the exact-topic cap stays independent of the structural budget`() {
        val idx = index(budget = Long.MAX_VALUE, topics = 100_000)
        repeat(100_000) { assertEquals(ApplyResult.NEW_TOPIC, idx.apply(rec("t/$it"))) }
        assertEquals(TopicAdmission.EXACT_LIMIT, idx.admission("t/next"))
        assertFalse(idx.structureLimitReached)
    }

    @Test
    fun `the default budget holds the cardinality fixture`() {
        val idx = index()
        repeat(100_000) { n -> assertEquals(ApplyResult.NEW_TOPIC, idx.apply(rec("load/card/g-${n / 1_000}/t-$n"))) }
        assertTrue(idx.structuralBytes < 67_108_864, "bytes ${idx.structuralBytes}")
    }

    @Test
    fun `a rejected deep topic never evicts history or payloads`() = runTest {
        val small = RuntimeLimits(payloadBudgetBytes = 10, topologyBudgetBytes = 100_000)
        val ingress = IngressQueue(small)
        val o = StateOwner(small, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) }
        ingress.offer(rec("kept", payload = ByteArray(10)))
        ingress.offer(rec("/".repeat(4_095), payload = ByteArray(10)))
        runCurrent()
        o.withState {
            assertEquals(1, history.count)
            assertEquals(0, history.evicted)
            assertEquals(1, index.untrackedDeliveries)
            assertEquals(0, governor.payloadsRejected)
        }
    }

    @Test
    fun `history records share their node's topic string`() = runTest {
        val limits = RuntimeLimits()
        val ingress = IngressQueue(limits)
        val o = StateOwner(limits, ingress, StandardTestDispatcher(testScheduler)).also { it.start(backgroundScope) }
        ingress.offer(rec(StringBuilder("a/").append("b").toString()))
        ingress.offer(rec(StringBuilder("a/").append("b").toString()))
        runCurrent()
        o.withState {
            val path = index.find("a/b")!!.path
            history.forTopic("a/b").forEach { assertSame(path, it.topic) }
            assertSame(path, index.find("a/b")!!.latest!!.topic)
        }
    }
}
