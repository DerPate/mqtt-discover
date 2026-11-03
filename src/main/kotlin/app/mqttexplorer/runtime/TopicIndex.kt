package app.mqttexplorer.runtime

import app.mqttexplorer.core.MessageRecord
import app.mqttexplorer.core.RuntimeLimits
import app.mqttexplorer.core.TopicNames

enum class ApplyResult { NEW_TOPIC, UPDATED, UNTRACKED }

/** Topic tree with exact-topic latest values and aggregates; state-owner thread only. Work per record is O(depth). */
class TopicIndex(private val limits: RuntimeLimits) {
    var root = TopicNode("", "", 0, null)
        private set
    var exactTopicCount = 0
        private set
    var untrackedDeliveries = 0L
        private set
    var inventoryComplete = true
        private set
    private var dirty = HashSet<TopicNode>()

    fun apply(record: MessageRecord): ApplyResult {
        val levels = TopicNames.levels(record.topic)
        val known = find(levels)
        if (known == null && exactTopicCount >= limits.topologyMaxTopics) {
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
        node.latest = record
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

    fun drainDirty(): Set<TopicNode> = dirty.also { dirty = HashSet() }

    fun clear() {
        root = TopicNode("", "", 0, null)
        exactTopicCount = 0
        untrackedDeliveries = 0
        inventoryComplete = true
        dirty = HashSet()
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
                TopicNode(l, if (parent === root) l else parent.path + "/" + l, i + 1, parent)
            }
        }
        return n
    }
}
