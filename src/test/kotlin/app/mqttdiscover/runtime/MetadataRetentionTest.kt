package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PropertyRetention
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** MQTT 5 properties under the shared storage budget (D24). */
class MetadataRetentionTest {
    private class Rig(budget: Long, historyMaxCount: Int = 100_000) {
        val limits = RuntimeLimits(payloadBudgetBytes = budget, historyMaxCount = historyMaxCount)
        val ledger = PayloadLedger(budget)
        val index = TopicIndex(limits, ledger)
        val history = HistoryStore(limits, ledger)
        val governor = MemoryGovernor(ledger, history, index)
        val selection = Selection(history, ledger)

        /** As StateOwner.apply: index and history take over the governor's admission hold. */
        fun ingest(r: MessageRecord): MessageRecord = governor.admit(r).also {
            index.apply(it)
            history.add(it)
            selection.onApplied(it)
            ledger.releaseRecord(it, Holder.ADMISSION)
        }

        /** Property bytes actually reachable from history, latest values and the pin, each object once. */
        fun reachablePropertyBytes(): Long {
            val seen = Collections.newSetFromMap(IdentityHashMap<PublishProperties, Boolean>())
            val records = topics().flatMap { history.forTopic(it.path) + listOfNotNull(it.latest) }
            records.mapNotNullTo(seen) { it.properties }
            return seen.sumOf { RecordFootprint.propertiesBytes(it) }
        }

        private fun topics(): List<TopicNode> {
            val out = ArrayList<TopicNode>()
            fun walk(n: TopicNode) {
                out += n
                n.children.values.forEach(::walk)
            }
            walk(index.root)
            return out
        }
    }

    private fun propsRecord(topic: String = "t", chars: Int = 10_000) = rec(topic, text = "", props = heavyProps(chars = chars))

    @Test
    fun `a property-only stream stays within the budget`() {
        val g = Rig(100_000)
        repeat(50) {
            g.ingest(propsRecord())
            assertTrue(g.ledger.usedBytes <= 100_000, "used ${g.ledger.usedBytes}")
            assertTrue(g.reachablePropertyBytes() <= 100_000, "reachable ${g.reachablePropertyBytes()}")
        }
        assertTrue(g.ledger.usedBytes > 0)
        assertTrue(g.history.evicted > 0)
    }

    @Test
    fun `a rejected body keeps its properties and pays for them`() {
        val g = Rig(1_000_000)
        val r = rec("t", text = null, size = 30_000_000, props = heavyProps(chars = 1_000))
        val admitted = g.ingest(r)
        assertSame(r.properties, admitted.properties)
        assertEquals(RecordFootprint.propertiesBytes(r.properties), g.ledger.usedBytes)
    }

    @Test
    fun `a record whose properties cannot fit keeps only its metadata`() {
        val g = Rig(1_000)
        val r = rec("t", text = "hi", props = heavyProps(chars = 10_000))
        val admitted = g.ingest(r)
        assertNull(admitted.properties)
        assertEquals(PropertyRetention.NOT_RETAINED, admitted.propertyRetention)
        assertEquals(r.topic, admitted.topic)
        assertEquals(r.payloadSize, admitted.payloadSize)
        assertEquals(r.qos, admitted.qos)
        assertEquals(PropertyRetention.NOT_RETAINED, g.index.find("t")!!.latest!!.propertyRetention)
        assertEquals(1, g.governor.propertiesDropped)
        assertTrue(g.ledger.usedBytes <= 1_000)
    }

    @Test
    fun `dropping a latest value releases its properties too`() {
        val g = Rig(30_000, historyMaxCount = 1)
        g.ingest(propsRecord("a"))
        g.ingest(propsRecord("b"))
        assertEquals(PropertyRetention.NOT_RETAINED, g.index.find("a")!!.latest!!.propertyRetention)
        assertEquals(PropertyRetention.RETAINED, g.index.find("b")!!.latest!!.propertyRetention)
        assertTrue(g.ledger.usedBytes <= 30_000)
    }

    @Test
    fun `a pinned record keeps its properties while newer ones are evicted`() {
        val g = Rig(60_000)
        val first = g.ingest(propsRecord())
        g.selection.select("t")
        g.selection.pin(first.receiveId, g.index)
        repeat(10) {
            g.ingest(propsRecord())
            assertTrue(g.ledger.usedBytes <= 60_000, "used ${g.ledger.usedBytes}")
        }
        assertTrue(g.history.contains(first))
        assertSame(first.properties, g.selection.snapshot(g.index)!!.shown!!.properties)
        g.selection.unpin()
        repeat(3) { g.ingest(propsRecord()) }
        assertTrue(!g.history.contains(first), "an unpinned record is evictable again")
        assertTrue(g.ledger.usedBytes <= 60_000)
    }

    @Test
    fun `clear releases every property byte`() {
        val g = Rig(1_000_000)
        repeat(5) { g.ingest(propsRecord("t$it")) }
        assertTrue(g.ledger.usedBytes > 0)
        g.selection.clear()
        g.index.clear()
        g.history.clear()
        assertEquals(0, g.ledger.usedBytes)
    }

    @Test
    fun `an admitted record keeps duplicate user properties and exact correlation data`() {
        val g = Rig(1_000_000)
        val corr = byteArrayOf(0, -1, 7)
        val props = PublishProperties(
            correlationData = Payload.takeOwnership(corr.copyOf()),
            userProperties = listOf(UserProperty("k", "1"), UserProperty("k", "1"), UserProperty("a", "")),
        )
        val r = rec("t", props = props)
        assertSame(r, g.ingest(r))
        assertEquals(PropertyRetention.RETAINED, r.propertyRetention)
        assertTrue(r.properties!!.correlationData!!.copyBytes().contentEquals(corr))
    }

    @Test
    fun `an MQTT 3 record is not mistaken for dropped properties`() {
        assertEquals(PropertyRetention.NOT_APPLICABLE, rec("t").propertyRetention)
    }
}
