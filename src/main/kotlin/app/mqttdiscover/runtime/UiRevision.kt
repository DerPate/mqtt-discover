package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation

/** Full snapshot of the visible tree; any revision can replace any older one, so conflation loses nothing (§6). */
data class UiRevision(
    val generation: Generation,
    val revision: Long,
    val rows: List<RowSummary>,
    val totalTopics: Int,
    val totalMessages: Long,
    val inventoryComplete: Boolean,
    val status: StatusCounters,
    val oldestIncludedReceiveNanos: Long?,
    val handoffNanos: Long,
    val selection: SelectionSnapshot? = null,
    val topicCapacityReached: Boolean = false,
    val topicQuery: TopicQuery = TopicQuery(),
    val matchCount: Int = 0,
) {
    companion object {
        val EMPTY = UiRevision(Generation(1), 0, emptyList(), 0, 0, true, StatusCounters.ZERO, null, 0)
    }
}
