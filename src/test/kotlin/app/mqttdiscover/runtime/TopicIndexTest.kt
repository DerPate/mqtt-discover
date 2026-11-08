package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TopicIndexTest {
    private val idx = TopicIndex(RuntimeLimits())

    @Test
    fun `exact topic rule and aggregates`() {
        idx.apply(rec("fleet/truck-001", "online"))
        idx.apply(rec("fleet/truck-001/gps", "{}"))
        idx.apply(rec("fleet/truck-001/gps", "{}"))
        val truck = idx.find("fleet/truck-001")!!
        val fleet = idx.find("fleet")!!
        assertEquals("online", truck.latest!!.payload!!.decodeUtf8())
        assertEquals(3, truck.messageCount)
        assertEquals(1, truck.descendantTopicCount)
        assertNull(fleet.latest)
        assertEquals(3, fleet.messageCount)
        assertEquals(2, fleet.descendantTopicCount)
    }

    @Test
    fun `empty levels are distinct nodes`() {
        listOf("/a", "a//b", "a/", "a").forEach { idx.apply(rec(it)) }
        assertNotNull(idx.find("/a"))
        assertNotNull(idx.find("a//b"))
        assertNotNull(idx.find("a/"))
        assertNotEquals(idx.find("a/"), idx.find("a"))
        assertEquals("", idx.find("a/")!!.segment)
        assertEquals("a/", idx.find("a/")!!.path)
        assertEquals(4, idx.exactTopicCount)
    }

    @Test
    fun `topic names are kept exactly`() {
        listOf("Plant/A", "plant/a", "plant/a ", "café", "café").forEach { idx.apply(rec(it)) }
        assertEquals(5, idx.exactTopicCount)
    }

    @Test
    fun `last activity propagates to all ancestors`() {
        idx.apply(rec("a/b/c", nanos = 100))
        idx.apply(rec("a/x", nanos = 200))
        assertEquals(200, idx.find("a")!!.lastActivityNanos)
        assertEquals(100, idx.find("a/b")!!.lastActivityNanos)
        assertEquals(100, idx.find("a/b/c")!!.lastActivityNanos)
    }

    @Test
    fun `dirty set contains changed node and ancestors only`() {
        idx.apply(rec("a/b"))
        idx.apply(rec("x/y"))
        idx.drainDirty()
        idx.apply(rec("x/y"))
        assertEquals(setOf("x/y", "x"), idx.drainDirty().filter { it.depth > 0 }.map { it.path }.toSet())
        assertTrue(idx.drainDirty().isEmpty())
    }

    @Test
    fun `topology limit stops adding topics and marks inventory incomplete`() {
        val small = TopicIndex(RuntimeLimits(topologyMaxTopics = 2))
        assertEquals(ApplyResult.NEW_TOPIC, small.apply(rec("a")))
        assertEquals(ApplyResult.NEW_TOPIC, small.apply(rec("b")))
        assertEquals(ApplyResult.UNTRACKED, small.apply(rec("c/d")))
        assertEquals(ApplyResult.UPDATED, small.apply(rec("a")))
        assertNull(small.find("c"))
        assertEquals(1, small.untrackedDeliveries)
        assertFalse(small.inventoryComplete)
        assertEquals(2, small.exactTopicCount)
    }

    @Test
    fun `structural ancestor cannot become exact at the topic cap`() {
        val small = TopicIndex(RuntimeLimits(topologyMaxTopics = 1))
        assertEquals(ApplyResult.NEW_TOPIC, small.apply(rec("a/b")))
        assertFalse(small.wouldTrack("a"))
        assertEquals(ApplyResult.UNTRACKED, small.apply(rec("a")))
        assertNull(small.find("a")!!.latest)
        assertEquals(1, small.exactTopicCount)
        assertEquals(1, small.untrackedDeliveries)
        assertTrue(small.wouldTrack("a/b"))
        assertEquals(ApplyResult.UPDATED, small.apply(rec("a/b")))
    }

    @Test
    fun `structural ancestor below the cap becomes exact`() {
        val small = TopicIndex(RuntimeLimits(topologyMaxTopics = 2))
        small.apply(rec("a/b"))
        assertTrue(small.wouldTrack("a"))
        assertEquals(ApplyResult.NEW_TOPIC, small.apply(rec("a")))
        assertEquals(2, small.exactTopicCount)
        assertEquals(0, small.untrackedDeliveries)
    }

    @Test
    fun `clear resets counters and inventory`() {
        val small = TopicIndex(RuntimeLimits(topologyMaxTopics = 1))
        small.apply(rec("a"))
        small.apply(rec("b"))
        small.clear()
        assertEquals(0, small.exactTopicCount)
        assertEquals(0, small.untrackedDeliveries)
        assertTrue(small.inventoryComplete)
        assertEquals(0, small.root.messageCount)
        assertTrue(small.root.children.isEmpty())
        assertEquals(ApplyResult.NEW_TOPIC, small.apply(rec("b")))
    }
}
