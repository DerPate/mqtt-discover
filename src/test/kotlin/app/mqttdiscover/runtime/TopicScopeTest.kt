package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.testing.PerfBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TopicScopeTest {
    private val idx = TopicIndex(RuntimeLimits())

    private fun topics(vararg t: String) = t.forEach { idx.apply(rec(it)) }

    @Test
    fun `exact topic with children cascades`() {
        topics("a", "a/b", "a/b/c", "x")
        val s = TopicScope.collect(idx, listOf("a"))
        assertEquals(listOf("a", "a/b", "a/b/c"), s.topics)
        assertEquals(2, s.belowSelected)
    }

    @Test
    fun `structural node contributes only descendants`() {
        topics("s/1", "s/2")
        val s = TopicScope.collect(idx, listOf("s"))
        assertEquals(listOf("s/1", "s/2"), s.topics)
        assertEquals(2, s.belowSelected)
    }

    @Test
    fun `parent and child both selected are deduplicated`() {
        topics("a", "a/b", "a/b/c", "x")
        val s = TopicScope.collect(idx, listOf("a/b/c", "a"))
        assertEquals(listOf("a", "a/b", "a/b/c"), s.topics)
        assertEquals(1, s.belowSelected)
    }

    @Test
    fun `order follows the tree`() {
        topics("n/a", "n/10", "n/9", "m")
        assertEquals(listOf("m", "n/9", "n/10", "n/a"), TopicScope.collect(idx, listOf("n/a", "m", "n")).topics)
    }

    @Test
    fun `unknown path is ignored`() {
        topics("a")
        assertTrue(TopicScope.collect(idx, listOf("gone")).entries.isEmpty())
    }

    @Test
    fun `entries carry the latest record`() {
        idx.apply(rec("x", "old"))
        val last = rec("x", "new")
        idx.apply(last)
        assertSame(last, TopicScope.collect(idx, listOf("x")).entries.single { it.topic == "x" }.latest)
    }

    @Test
    fun `100k topic scope stays within budget`() {
        for (a in 0 until 10) for (b in 0 until 100) for (c in 0 until 100) idx.apply(rec("r/$a/$b/$c"))
        TopicScope.collect(idx, listOf("r"))
        val start = System.nanoTime()
        val s = TopicScope.collect(idx, listOf("r"))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(100_000, s.entries.size)
        println("TopicScope 100k: $ms ms")
        assertTrue(ms <= PerfBudget.current.ms(BUDGET_MS), "took $ms ms, budget ${PerfBudget.current.describe(BUDGET_MS)}")
    }

    private companion object {
        const val BUDGET_MS = 200L
    }
}
