package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import java.time.Instant

data class HistoryEntry(val receiveId: Long, val receivedAt: Instant, val size: Int, val retain: Boolean)

/** The comparison base (design §5.2); kept while set even after it leaves history. */
data class BaseEntry(val receiveId: Long, val receivedAt: Instant, val size: Int, val stillInHistory: Boolean)

/** What the Inspect pane shows for the selected tree path; built on the owner thread (spec §5, §15). */
data class SelectionSnapshot(
    val path: String,
    /** Increments whenever [shown] changes, so payload jobs can drop results for an older record. */
    val selectionRevision: Long,
    val shown: MessageRecord?,
    val pinned: Boolean,
    val pinnedStillInHistory: Boolean,
    val newerSincePinned: Int,
    /** This exact topic's history, newest first. */
    val history: List<HistoryEntry>,
    val historyOldestAt: Instant?,
    val isStructural: Boolean,
    val descendantTopics: Int,
    val messages: Long,
    val base: BaseEntry? = null,
    /** What the Changes view compares [shown] with: the base if set, else the next older history entry. */
    val compareWith: MessageRecord? = null,
    /** Increments whenever [shown], [compareWith] or [base] changes (the label says "vs base" or "vs previous"). */
    val compareRevision: Long = 0,
    /** The predecessor entry marked in the history list; `null` while a base is set. */
    val previousReceiveId: Long? = null,
)

/**
 * Selected path, pin and comparison base; owner thread only. A pin holds a PINNED ledger reference and the base a
 * COMPARE reference until they are released.
 */
internal class Selection(private val history: HistoryStore, private val ledger: PayloadLedger) {
    private var path: String? = null
    private var pinned: MessageRecord? = null
    private var newerSincePinned = 0
    private var revision = 0L
    private var lastShown: MessageRecord? = null
    private var base: MessageRecord? = null
    private var compareRevision = 0L
    private var lastCompared: List<MessageRecord?>? = null

    fun select(p: String?) {
        if (p == path) return
        unpin()
        clearBase()
        path = p
    }

    fun pin(receiveId: Long, index: TopicIndex) {
        val p = path ?: return
        val entries = history.forTopic(p)
        val i = entries.indexOfFirst { it.receiveId == receiveId }
        val record = if (i >= 0) entries[i] else index.find(p)?.latest?.takeIf { it.receiveId == receiveId } ?: return
        unpin()
        pinned = record
        newerSincePinned = maxOf(i, 0)
        ledger.retainRecord(record, Holder.PINNED)
        history.pin(record)
    }

    fun unpin() {
        val r = pinned ?: return
        ledger.releaseRecord(r, Holder.PINNED)
        if (r !== base) history.unpin(r)
        pinned = null
        newerSincePinned = 0
    }

    fun setBase(receiveId: Long, index: TopicIndex) {
        val p = path ?: return
        val record = history.forTopic(p).firstOrNull { it.receiveId == receiveId }
            ?: index.find(p)?.latest?.takeIf { it.receiveId == receiveId }
            ?: return
        clearBase()
        base = record
        ledger.retainRecord(record, Holder.COMPARE)
        history.pin(record)
    }

    fun clearBase() {
        val b = base ?: return
        ledger.releaseRecord(b, Holder.COMPARE)
        if (b !== pinned) history.unpin(b)
        base = null
    }

    fun onApplied(r: MessageRecord) {
        if (pinned != null && r.topic == path) newerSincePinned++
    }

    fun clear() {
        unpin()
        clearBase()
        path = null
        lastShown = null
    }

    fun snapshot(index: TopicIndex): SelectionSnapshot? {
        val p = path ?: return null
        val node = index.find(p) ?: return null
        val pin = pinned
        val shown = pin ?: node.latest
        if (shown !== lastShown) {
            lastShown = shown
            revision++
        }
        val records = history.forTopic(p)
        val b = base
        val predecessor = predecessorOf(shown, records)
        val compareWith = b ?: predecessor
        trackCompared(shown, compareWith, b)
        return SelectionSnapshot(
            path = p,
            selectionRevision = revision,
            shown = shown,
            pinned = pin != null,
            pinnedStillInHistory = pin != null && history.contains(pin),
            newerSincePinned = newerSincePinned,
            history = records.map { HistoryEntry(it.receiveId, it.receivedAt, it.payloadSize, it.retain) },
            historyOldestAt = records.lastOrNull()?.receivedAt,
            isStructural = node.latest == null,
            descendantTopics = node.descendantTopicCount,
            messages = node.messageCount,
            base = b?.let { BaseEntry(it.receiveId, it.receivedAt, it.payloadSize, history.contains(it)) },
            compareWith = compareWith,
            compareRevision = compareRevision,
            previousReceiveId = if (b == null) predecessor?.receiveId else null,
        )
    }

    private fun predecessorOf(shown: MessageRecord?, newestFirst: List<MessageRecord>): MessageRecord? {
        val i = newestFirst.indexOfFirst { it === shown }
        return if (i >= 0) newestFirst.getOrNull(i + 1) else null
    }

    /** Bumps [compareRevision] when the shown record, its comparison target or the base changes (by identity). */
    private fun trackCompared(vararg current: MessageRecord?) {
        val last = lastCompared
        if (last != null && last.size == current.size && last.indices.all { last[it] === current[it] }) return
        lastCompared = current.toList()
        compareRevision++
    }
}
