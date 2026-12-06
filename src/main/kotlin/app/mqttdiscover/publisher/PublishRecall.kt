package app.mqttdiscover.publisher

import app.mqttdiscover.core.Qos
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 16 MiB of recalled content across the application (design §3.6). */
const val RECALL_CONTENT_BYTES = 16_777_216L

/**
 * One draft accepted by Send (design §3.6). [draft] is the immutable value that was sent, or null when its content
 * was too large to keep; the row then still shows topic, size and [outcome]. Recalling never sends.
 */
data class RecallEntry(
    val id: Long,
    val workspaceId: WorkspaceId,
    val topic: String,
    val bytes: Int,
    val qos: Qos,
    val draft: PublisherDraft?,
    val outcome: String,
)

/**
 * Session-only recent sends of the whole application: at most [perWorkspace] entries per workspace and [total]
 * overall, oldest evicted first. Kept content is limited to [maxContentBytes] and reserved from the application's
 * storage envelope (D34); when either is short, the oldest entries keep their row but lose their content.
 */
class RecallPool(
    private val budget: AppResourceBudget,
    private val perWorkspace: Int = 50,
    private val total: Int = 200,
    private val maxContentBytes: Long = RECALL_CONTENT_BYTES,
) {
    private class Slot(var entry: RecallEntry, var cost: Long)

    private val slots = ArrayDeque<Slot>()
    private val _all = MutableStateFlow<List<RecallEntry>>(emptyList())

    /** Every workspace's entries, newest first. */
    val all: StateFlow<List<RecallEntry>> = _all.asStateFlow()

    var contentBytes = 0L
        private set

    @Synchronized
    fun add(entry: RecallEntry, cost: Long) {
        slots.addLast(Slot(entry, 0))
        while (slots.count { it.entry.workspaceId == entry.workspaceId } > perWorkspace) {
            remove(slots.first { it.entry.workspaceId == entry.workspaceId })
        }
        while (slots.size > total) remove(slots.first())
        val slot = slots.last()
        if (entry.draft != null && cost <= maxContentBytes) {
            while (contentBytes + cost > maxContentBytes) {
                if (!dropOldestContent(slot)) break
            }
            if (contentBytes + cost <= maxContentBytes && budget.tryAcquire(ResourceKind.STORAGE_BYTES, cost)) {
                slot.cost = cost
                contentBytes += cost
            }
        }
        if (slot.cost == 0L) slot.entry = entry.copy(draft = null)
        publish()
    }

    @Synchronized
    fun update(id: Long, outcome: String) {
        val slot = slots.firstOrNull { it.entry.id == id } ?: return
        if (slot.entry.outcome == outcome) return
        slot.entry = slot.entry.copy(outcome = outcome)
        publish()
    }

    @Synchronized
    fun clear(workspaceId: WorkspaceId) {
        slots.filter { it.entry.workspaceId == workspaceId }.forEach(::remove)
        publish()
    }

    private fun dropOldestContent(except: Slot): Boolean {
        val oldest = slots.firstOrNull { it !== except && it.cost > 0 } ?: return false
        release(oldest)
        oldest.entry = oldest.entry.copy(draft = null)
        return true
    }

    private fun remove(slot: Slot) {
        slots.remove(slot)
        release(slot)
    }

    private fun release(slot: Slot) {
        budget.release(ResourceKind.STORAGE_BYTES, slot.cost)
        contentBytes -= slot.cost
        slot.cost = 0
    }

    private fun publish() {
        _all.value = slots.reversed().map { it.entry }
    }
}

/** This workspace's view of [RecallPool]. */
class PublishRecall(private val pool: RecallPool, val workspaceId: WorkspaceId) {
    /** Records [draft] as accepted by Send; above [editLimitBytes] only its outcome and size are kept. */
    fun recordAccepted(op: PublishOperation, draft: PublisherDraft, editLimitBytes: Int) {
        val keep = when (val p = draft.payload) {
            is DraftPayload.Text -> true
            is DraftPayload.Original -> p.payload.size <= editLimitBytes
        }
        val entry = RecallEntry(op.id, workspaceId, op.topic, op.bytes, op.qos, draft.takeIf { keep }, op.text())
        pool.add(entry, if (keep) contentCost(draft) else 0)
    }

    fun get(id: Long): RecallEntry? = entries().firstOrNull { it.id == id }

    /** Newest first. */
    fun entries(): List<RecallEntry> = pool.all.value.filter { it.workspaceId == workspaceId }

    fun updateOutcome(id: Long, outcome: String) = pool.update(id, outcome)

    fun clear() = pool.clear(workspaceId)

    private companion object {
        const val ENTRY_OVERHEAD = 512L

        /** Conservative heap size: UTF-16 for text, raw bytes for original payloads, plus topic and properties. */
        fun contentCost(d: PublisherDraft): Long {
            val payload = when (val p = d.payload) {
                is DraftPayload.Text -> 2L * p.text.length
                is DraftPayload.Original -> p.payload.size.toLong()
            }
            val pr = d.properties
            val strings = d.topic.length + pr.contentType.length + pr.responseTopic.length + pr.correlationText.length +
                pr.expiryText.length + pr.userProperties.sumOf { it.name.length + it.value.length }
            return ENTRY_OVERHEAD + payload + 2L * strings
        }
    }
}
