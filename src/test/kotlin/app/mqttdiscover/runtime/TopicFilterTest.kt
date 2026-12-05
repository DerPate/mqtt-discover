package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TopicFilterTest {
    @Test
    fun matchingCollapsedDescendantAppearsWithoutChangingExpansion() = runTest {
        val limits = RuntimeLimits()
        val queue = IngressQueue(limits)
        val owner = StateOwner(limits, queue, StandardTestDispatcher(testScheduler))
        val bridge = UiBridge(owner, limits, LatencyRecorder(), memory = { null })
        owner.start(backgroundScope)
        queue.offer(rec("plant//temp"))
        queue.offer(rec("fleet/speed"))
        owner.setExpanded("fleet", true)
        owner.select("fleet/speed")
        runCurrent()
        bridge.tickNow()
        val unfiltered = bridge.revisions.value.rows.map { it.path }

        owner.setTopicQuery("never")
        owner.setTopicQuery("TeMp")
        runCurrent()
        bridge.tickNow()
        val result = bridge.revisions.value
        assertEquals(listOf("plant", "plant/", "plant//temp"), result.rows.map { it.path })
        assertEquals("fleet/speed", result.selection?.path)
        assertEquals(1, result.matchCount)
        assertEquals(2, result.totalTopics)

        queue.offer(rec("shed/temperature"))
        runCurrent()
        bridge.tickNow()
        assertEquals(2, bridge.revisions.value.matchCount)
        owner.setTopicQuery("+/#")
        runCurrent()
        bridge.tickNow()
        assertTrue(bridge.revisions.value.rows.isEmpty())
        assertEquals(0, bridge.revisions.value.matchCount)

        owner.setTopicQuery("")
        runCurrent()
        bridge.tickNow()
        val restored = bridge.revisions.value
        assertEquals(unfiltered + "shed", restored.rows.map { it.path })
        assertEquals("fleet/speed", restored.selection?.path)
        assertTrue(restored.topicQuery.revision > result.topicQuery.revision)
        assertEquals(setOf("fleet"), owner.withState { expanded.toSet() })
    }

    @Test
    fun wildcardCharactersAreLiteral() {
        assertFalse(TopicFilter.matches("plant/sensor", "+"))
        assertTrue(TopicFilter.matches("example/+/#", "+/#"))
    }
}
