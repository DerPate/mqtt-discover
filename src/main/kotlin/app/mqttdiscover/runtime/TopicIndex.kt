package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.TopicNames

enum class ApplyResult { NEW_TOPIC, UPDATED, UNTRACKED }

data class PendingWindow(val oldestReceiveNanos: Long, val firstProcessedNanos: Long)

/** Topic tree with exact-topic latest values and aggregates; state-owner thread only. Work per record is O(depth). */
class TopicIndex(private val limits: RuntimeLimits, private val ledger: PayloadLedger = PayloadLedger(limits.payloadBudgetBytes)) {
    var root = TopicNode("", "", 0, null)
        private set
    var exactTopicCount = 0
        private set
    var untrackedDeliveries = 0L
        private set
    var inventoryComplete = true
        private set
    private var dirty = HashSet<TopicNode>()
    private var window: PendingWindow? = null

    /** Exact topics whose latest record holds payload or property bytes, least recently active first. */
    private val payloadOrder = LinkedHashSet<TopicNode>()

    fun apply(record: MessageRecord): ApplyResult {
        val levels = TopicNames.levels(record.topic)
        val known = find(levels)
        if (!admits(known)) {
            untrackedDeliveries++
            inventoryComplete = false
            return ApplyResult.UNTRACKED
        }
        val node = known ?: create(levels)
        val isNew = node.latest == null
        if (isNew) {
            exactTopicCount++
            var a = node.parent
            while (a != null) {
                a.descendantTopicCount++
                a = a.parent
            }
        }
        node.latest?.let { ledger.releaseRecord(it, Holder.LATEST) }
        node.latest = record
        payloadOrder -= node
        ledger.retainRecord(record, Holder.LATEST)
        if ((record.payload?.size ?: 0) > 0 || record.properties != null) payloadOrder += node
        val w = window
        if (w == null) {
            window = PendingWindow(record.receivedNanos, System.nanoTime())
        } else if (record.receivedNanos < w.oldestReceiveNanos) {
            window = w.copy(oldestReceiveNanos = record.receivedNanos)
        }
        var n: TopicNode? = node
        while (n != null) {
            n.messageCount++
            if (record.receivedNanos > n.lastActivityNanos) n.lastActivityNanos = record.receivedNanos
            dirty += n
            n = n.parent
        }
        return if (isNew) ApplyResult.NEW_TOPIC else ApplyResult.UPDATED
    }

    fun find(path: String): TopicNode? = find(TopicNames.levels(path))

    /** False when [apply] would count the record as untracked (topology full and the topic is new). */
    fun wouldTrack(topic: String): Boolean = admits(find(TopicNames.levels(topic)))

    /** The one exact-topic admission rule for [apply] and [wouldTrack]: a structural ancestor is a new exact topic too. */
    private fun admits(known: TopicNode?): Boolean = known?.latest != null || exactTopicCount < limits.topologyMaxTopics

    /**
     * Replaces the least recently active latest payload and properties with not-retained markers; topic metadata and
     * counters stay.
     */
    fun dropLeastRecentlyActiveLatest(): Boolean {
        val node = payloadOrder.firstOrNull() ?: return false
        payloadOrder -= node
        val latest = node.latest!!
        ledger.releaseRecord(latest, Holder.LATEST)
        node.latest =
            latest.copy(payload = null, properties = null, propertiesDropped = latest.propertiesDropped || latest.properties != null)
        dirty += node
        return true
    }

    fun drainDirty(): Set<TopicNode> = dirty.also { dirty = HashSet() }

    /** Receive time of the oldest record and processing time of the first record applied since the last call. */
    fun takePendingWindow(): PendingWindow? = window.also { window = null }

    fun clear() {
        root = TopicNode("", "", 0, null)
        exactTopicCount = 0
        untrackedDeliveries = 0
        inventoryComplete = true
        dirty = HashSet()
        window = null
        payloadOrder.clear()
        ledger.releaseAll(Holder.LATEST)
    }

    private fun find(levels: List<String>): TopicNode? {
        var n = root
        for (l in levels) n = n.mutableChildren[l] ?: return null
        return n
    }

    private fun create(levels: List<String>): TopicNode {
        var n = root
        for ((i, l) in levels.withIndex()) {
            val parent = n
            n = parent.mutableChildren.getOrPut(l) {
                parent.sortedCache = null
                TopicNode(l, if (parent === root) l else parent.path + "/" + l, i + 1, parent)
            }
        }
        return n
    }
}
