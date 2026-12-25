package app.mqttdiscover.publisher

import app.mqttdiscover.payload.PayloadEncoding

/** Everything the Publish tab shows for one workspace. */
data class PublishState(
    val draft: PublisherDraft,
    val errors: Map<DraftField, String>,
    val summary: String,
    val canSend: Boolean,
    val result: ResultLine?,
    val target: PublishTarget?,
    val original: ReadOnlyPayload?,
    val editLimitBytes: Int,
    val editRejected: Boolean = false,
    val decodedBytes: Int? = DraftValidator.decodedPayloadBytes(draft),
    val conversionError: String? = null,
    /** File waiting for the replace confirmation (design §3.5), or null. */
    val pendingFile: String? = null,
    /** Recent sends or Saved messages dialog, when open. */
    val library: LibraryMode? = null,
)

interface PublishActions {
    fun edit(transform: (PublisherDraft) -> PublisherDraft)
    fun switchEncoding(encoding: PayloadEncoding)
    fun send()
    fun loadPayloadFile() {}
    fun openLibrary(mode: LibraryMode) {}
    fun saveDraftAs() {}
    fun confirmPayloadFile() {}
    fun cancelPayloadFile() {}
}

enum class LibraryMode { RECENT, SAVED }

/** One message in the Recent sends or Saved messages list. [loadable] is false when its content was not kept. */
data class LibraryRow(val id: String, val title: String, val detail: String, val loadable: Boolean)
