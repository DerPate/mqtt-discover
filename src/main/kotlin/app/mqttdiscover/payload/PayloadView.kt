package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord

/** [CHANGES] is drawn from `CompareJobs`; [PayloadJobs] shows nothing for it and releases its formatted copy. */
enum class ViewMode { RAW, FORMATTED, CHANGES }

enum class GutterMode { LINE_NUMBERS, BYTE_OFFSETS }

enum class NoticeKind { INFO, WARN }

data class Notice(val kind: NoticeKind, val text: String)

/** What the payload viewer shows for one selection revision; produced off the UI thread by [PayloadJobs]. */
sealed interface PayloadView {
    val selectionRevision: Long

    data class None(override val selectionRevision: Long) : PayloadView
    data class Loading(override val selectionRevision: Long) : PayloadView

    /** "Empty payload (0 bytes)." */
    data class Empty(override val selectionRevision: Long) : PayloadView
    data class NotRetained(override val selectionRevision: Long) : PayloadView

    data class Ready(
        override val selectionRevision: Long,
        val record: MessageRecord,
        /** The original payload, or a separate formatted copy; the original is never modified. */
        val src: ByteSource,
        val index: RowIndex,
        val mode: ViewMode,
        val json: Boolean,
        val gutter: GutterMode,
        val notice: Notice?,
    ) : PayloadView
}

sealed interface SearchState {
    data object Idle : SearchState
    data object Running : SearchState
    data class Done(val selectionRevision: Long, val result: SearchResult) : SearchState
}
