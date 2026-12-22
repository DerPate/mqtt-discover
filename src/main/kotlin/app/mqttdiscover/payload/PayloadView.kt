package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.MessageRecord

/**
 * [HEX] and [BASE64] show the original bytes; [CHANGES] is drawn from `CompareJobs`, and [PayloadJobs] shows nothing
 * for it and releases its formatted copy.
 */
enum class ViewMode { RAW, FORMATTED, HEX, BASE64, CHANGES }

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
        /** What can be folded (D49); null when there is nothing, too much, or no storage for it. */
        val blocks: JsonBlocks? = null,
    ) : PayloadView

    /**
     * The original bytes as Hex or Base64 rows. [binary] means the payload is not UTF-8 text, so Raw and Formatted
     * would be lossy and show these rows instead (design §3.5).
     */
    data class Bytes(override val selectionRevision: Long, val record: MessageRecord, val rows: EncodedPayloadRows, val binary: Boolean) :
        PayloadView
}

sealed interface SearchState {
    data object Idle : SearchState
    data object Running : SearchState

    /** [result] holds rows of [index]; a view with another index must not use them. */
    data class Done(val index: RowIndex, val query: String, val result: SearchResult) : SearchState
}
