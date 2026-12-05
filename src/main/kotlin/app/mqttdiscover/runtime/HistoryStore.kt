package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.ResourceKind
import java.time.Instant
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Session history bounded by [RuntimeLimits.historyMaxCount] (oldest first, pinned or not) and, through
 * [MemoryGovernor], by the shared payload budget (oldest unpinned first). Every entry also counts against the
 * application-wide history envelope (D34); when that is full the oldest entry of this workspace makes room. Per-topic
 * lists hold the same record instances as the global FIFO (spec §5). Owner thread only.
 */
class HistoryStore(private val limits: RuntimeLimits, private val ledger: PayloadLedger) {
    private val all = ArrayDeque<MessageRecord>()
    private val byTopic = HashMap<String, ArrayDeque<MessageRecord>>()
    private val pinned: MutableSet<MessageRecord> = Collections.newSetFromMap(IdentityHashMap())

    val count: Int get() = all.size
    var bytes = 0L
        private set
    val oldestAt: Instant? get() = all.firstOrNull()?.receivedAt

    /** History removals since the last clear, by count cap or memory pressure. Never touches message counters. */
    var evicted = 0L
        private set

    fun add(r: MessageRecord) {
        while (!ledger.budget.tryAcquire(ResourceKind.HISTORY_COUNT, 1)) {
            if (all.isEmpty()) {
                evicted++
                return
            }
            remove(0)
        }
        all.addLast(r)
        byTopic.getOrPut(r.topic) { ArrayDeque() }.addLast(r)
        ledger.retainRecord(r, Holder.HISTORY)
        bytes += storedBytes(r)
        while (all.size > limits.historyMaxCount) remove(0)
    }

    fun forTopic(topic: String): List<MessageRecord> = byTopic[topic]?.asReversed()?.toList() ?: emptyList()

    /** History of [path] and every topic below it, oldest first; `a/b` covers `a/b/c` but not `a/bc`. */
    fun recordsUnder(path: String): List<MessageRecord> {
        val prefix = "$path/"
        return all.filter { it.topic == path || it.topic.startsWith(prefix) }
    }

    fun contains(r: MessageRecord): Boolean = byTopic[r.topic]?.any { it === r } == true

    /** Evicts the oldest unpinned entry whose payload or properties only history keeps, so the eviction frees bytes. */
    fun evictOldestFreeing(): Boolean {
        if (ledger.countHeldOnlyBy(Holder.HISTORY) == 0) return false
        val i = all.indexOfFirst { r -> r !in pinned && ledger.freesOnRelease(r, Holder.HISTORY) }
        if (i < 0) return false
        remove(i)
        return true
    }

    fun pin(r: MessageRecord) {
        if (contains(r)) pinned += r
    }

    fun unpin(r: MessageRecord) {
        pinned -= r
    }

    fun clear() {
        ledger.budget.release(ResourceKind.HISTORY_COUNT, all.size.toLong())
        all.clear()
        byTopic.clear()
        pinned.clear()
        ledger.releaseAll(Holder.HISTORY)
        bytes = 0
        evicted = 0
    }

    private fun remove(i: Int) {
        val r = all.removeAt(i)
        val list = byTopic.getValue(r.topic)
        list.removeAt(list.indexOfFirst { it === r })
        if (list.isEmpty()) byTopic.remove(r.topic)
        pinned -= r
        ledger.releaseRecord(r, Holder.HISTORY)
        ledger.budget.release(ResourceKind.HISTORY_COUNT, 1)
        bytes -= storedBytes(r)
        evicted++
    }

    private fun storedBytes(r: MessageRecord): Long = (r.payload?.size ?: 0) + RecordFootprint.propertiesBytes(r.properties)
}
