package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import java.time.Instant

data class HistoryEntry(val receiveId: Long, val receivedAt: Instant, val size: Int, val retain: Boolean)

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
)

/** Selected path and pin; owner thread only. A pin holds a PINNED ledger reference until it is released. */
internal class Selection(private val history: HistoryStore, private val ledger: PayloadLedger) {
    private var path: String? = null
    private var pinned: MessageRecord? = null
    private var newerSincePinned = 0
    private var revision = 0L
    private var lastShown: MessageRecord? = null

    fun select(p: String?) {
        if (p == path) return
        unpin()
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
        record.payload?.let { ledger.retain(it, Holder.PINNED) }
        history.pin(record)
    }

    fun unpin() {
        val r = pinned ?: return
        r.payload?.let { ledger.release(it, Holder.PINNED) }
        history.unpin(r)
        pinned = null
        newerSincePinned = 0
    }

    fun onApplied(r: MessageRecord) {
        if (pinned != null && r.topic == path) newerSincePinned++
    }

    fun clear() {
        unpin()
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
        )
    }
}
