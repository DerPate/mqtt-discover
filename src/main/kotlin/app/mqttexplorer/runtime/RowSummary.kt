package app.mqttexplorer.runtime

/** Immutable row of the visible tree. [lastActivityNanos] is monotonic (System.nanoTime), never wall clock. */
data class RowSummary(
    val path: String,
    val segment: String,
    val depth: Int,
    val hasChildren: Boolean,
    val expanded: Boolean,
    val descendantTopics: Int,
    val messages: Long,
    val lastActivityNanos: Long,
    val preview: PreviewText,
)
