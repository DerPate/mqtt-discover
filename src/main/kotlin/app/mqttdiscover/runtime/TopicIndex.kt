package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.TopicNames
import app.mqttdiscover.workspace.ResourceKind
import java.util.EnumSet

enum class ApplyResult { NEW_TOPIC, UPDATED, UNTRACKED }

enum class TopicAdmission { TRACKABLE, EXACT_LIMIT, STRUCTURE_LIMIT }

data class PendingWindow(val oldestReceiveNanos: Long, val firstProcessedNanos: Long)

/** Topic tree with exact-topic latest values and aggregates; state-owner thread only. Work per record is O(depth). */
class TopicIndex(private val limits: RuntimeLimits, private val ledger: PayloadLedger = PayloadLedger(limits.payloadBudgetBytes)) {
    private val budget get() = ledger.budget
    private val structure = TopicStructure(limits.topologyBudgetBytes)
    val root: TopicNode get() = structure.root
    var topologyRevision = 0L
        private set
    var exactTopicCount = 0
        private set
    var untrackedDeliveries = 0L
        private set
    var inventoryComplete = true
        private set

    /** Estimated bytes of every node and path string in the tree (D25); compared to the structural budget. */
    val structuralBytes: Long get() = structure.bytes

    private val rejections = EnumSet.noneOf(TopicAdmission::class.java)

    /** A new topic was refused for structural capacity since the last clear. */
    val structureLimitReached: Boolean get() = TopicAdmission.STRUCTURE_LIMIT in rejections

    /** Why the most recent untracked delivery was refused; picks the tree header marker. */
    var lastRejection: TopicAdmission? = null
        private set
    private var dirty = HashSet<TopicNode>()
    private var window: PendingWindow? = null

    /** Exact topics whose latest record holds payload or property bytes, least recently active first. */
    private val payloadOrder = LinkedHashSet<TopicNode>()

    fun apply(record: MessageRecord): ApplyResult {
        val levels = TopicNames.levels(record.topic)
        val (deepest, matched) = structure.walk(levels)
        val verdict = reserve(levels, deepest, matched)
        if (verdict != TopicAdmission.TRACKABLE) {
            untrackedDeliveries++
            inventoryComplete = false
            lastRejection = verdict
            rejections += verdict
            return ApplyResult.UNTRACKED
        }
        val node = if (matched == levels.size) deepest else structure.create(levels, record.topic, deepest, matched)
        val isNew = node.latest == null
        if (isNew) {
            topologyRevision++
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

    fun find(path: String): TopicNode? {
        val levels = TopicNames.levels(path)
        val (node, matched) = structure.walk(levels)
        return if (matched == levels.size) node else null
    }

    /** False when [apply] would count the record as untracked (topology full and the topic is new). */
    fun wouldTrack(topic: String): Boolean = admission(topic) == TopicAdmission.TRACKABLE

    /**
     * The one admission rule for [apply] and [wouldTrack]. An existing exact topic always updates; anything else,
     * including a structural ancestor, is a new exact topic and must fit the topic cap and, for its missing nodes,
     * the structural budget. Nothing is allocated to decide.
     */
    fun admission(topic: String): TopicAdmission {
        val levels = TopicNames.levels(topic)
        val (deepest, matched) = structure.walk(levels)
        return admission(levels, deepest, matched)
    }

    /** Topic text for a record on an existing exact topic: the node's own path, so history shares one string. */
    fun canonical(record: MessageRecord): MessageRecord {
        val path = find(record.topic)?.path ?: return record
        return if (path === record.topic) record else record.copy(topic = path)
    }

    private fun admission(levels: List<String>, deepest: TopicNode, matched: Int): TopicAdmission = when {
        isExisting(levels, deepest, matched) -> TopicAdmission.TRACKABLE
        exactTopicCount >= limits.topologyMaxTopics || budget.available(ResourceKind.EXACT_TOPICS) < 1 -> TopicAdmission.EXACT_LIMIT
        structure.cost(levels, deepest, matched, structureRoom) == null -> TopicAdmission.STRUCTURE_LIMIT
        else -> TopicAdmission.TRACKABLE
    }

    private val structureRoom: Long get() = minOf(
        limits.topologyBudgetBytes - structure.bytes,
        budget.available(ResourceKind.STRUCTURE_BYTES),
    )

    /**
     * Runs [admission], then takes a new exact topic and its missing nodes from the application-wide envelopes (D34). Another workspace can
     * have used them since [admission] looked, so this can still refuse; [clear] returns everything at once.
     */
    private fun reserve(levels: List<String>, deepest: TopicNode, matched: Int): TopicAdmission {
        val verdict = admission(levels, deepest, matched)
        if (verdict != TopicAdmission.TRACKABLE || isExisting(levels, deepest, matched)) return verdict
        if (!budget.tryAcquire(ResourceKind.EXACT_TOPICS, 1)) return TopicAdmission.EXACT_LIMIT
        val cost = structure.cost(levels, deepest, matched, structureRoom)
        if (cost != null && budget.tryAcquire(ResourceKind.STRUCTURE_BYTES, cost)) return TopicAdmission.TRACKABLE
        budget.release(ResourceKind.EXACT_TOPICS, 1)
        return TopicAdmission.STRUCTURE_LIMIT
    }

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
        budget.release(ResourceKind.EXACT_TOPICS, exactTopicCount.toLong())
        budget.release(ResourceKind.STRUCTURE_BYTES, structure.bytes)
        topologyRevision++
        structure.clear()
        rejections.clear()
        lastRejection = null
        exactTopicCount = 0
        untrackedDeliveries = 0
        inventoryComplete = true
        dirty = HashSet()
        window = null
        payloadOrder.clear()
        ledger.releaseAll(Holder.LATEST)
    }
}

private fun isExisting(levels: List<String>, deepest: TopicNode, matched: Int) = matched == levels.size && deepest.latest != null
