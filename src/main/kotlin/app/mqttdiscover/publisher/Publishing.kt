package app.mqttdiscover.publisher

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.payload.PayloadFiles
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.workspace.WorkspaceIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/**
 * Publishing in one workspace (D53): the draft, payload files, saved messages, Recent sends and which of their
 * dialogs is open, as one [state] and one set of actions. Compose-free; the Publish tab only renders it.
 */
// One set of publish actions for the tab and its dialogs is the point of this module (D53); splitting it would make
// App assemble them again.
@Suppress("TooManyFunctions")
class Publishing internal constructor(
    /** The draft itself; the workspace resets and releases it. */
    val controller: PublisherController,
    private val recall: PublishRecall,
    recallPool: RecallPool,
    files: PayloadFiles,
    savedStore: SavedMessageStore,
    scope: CoroutineScope,
    maxPayloadBytes: Int,
    localIntent: () -> WorkspaceIntent,
    isCurrent: (WorkspaceIntent) -> Boolean,
    chooser: PayloadFileChooser,
    profile: () -> Pair<String, String>?,
) : PublishActions by controller {
    private val noticeChannel = Channel<String>(NOTICE_BUFFER, BufferOverflow.DROP_OLDEST)

    /**
     * Notices for the workspace's notice line; kept until someone collects them, so a background tab loses none.
     * Only one listener may collect them: a second one fails at once instead of quietly taking some of the notices.
     */
    val notices: Flow<String> = noticeChannel.consumeAsFlow()

    private fun notify(text: String) {
        noticeChannel.trySend(text)
    }

    private val payloadFiles = PayloadFileController(
        publisher = controller,
        files = files,
        scope = scope,
        maxBytes = maxPayloadBytes,
        localIntent = localIntent,
        isCurrent = isCurrent,
        chooseLoad = chooser::chooseLoad,
        chooseSave = chooser::chooseSave,
        notify = ::notify,
    )
    private val saved = SavedMessagesController(savedStore, controller, scope, profile, ::notify)
    private val library = MutableStateFlow<LibraryMode?>(null)

    // Unconfined: an edit is in [state] before edit() returns, so the editor never reads a stale draft. When two threads
    // change the draft at once, each still sees its own change; [state] settles on the latest values of both.
    private val immediate = scope + Dispatchers.Unconfined

    private class Form(
        val draft: PublisherDraft,
        val errors: Map<DraftField, String>,
        val summary: String,
        val canSend: Boolean,
        val result: ResultLine?,
    )

    private class Extras(
        val original: ReadOnlyPayload?,
        val editRejected: Boolean,
        val decodedBytes: Int?,
        val conversionError: String?,
        val pendingFile: String?,
    )

    private val form = combine(controller.draft, controller.errors, controller.summary, controller.canSend, controller.result, ::Form)
    private val extras = combine(
        controller.original,
        controller.editRejected,
        controller.decodedBytes,
        controller.conversionError,
        payloadFiles.pendingReplace,
        ::Extras,
    )

    val state: StateFlow<PublishState> = combine(form, extras, library) { f, e, l ->
        PublishState(
            draft = f.draft,
            errors = f.errors,
            summary = f.summary,
            canSend = f.canSend,
            result = f.result,
            original = e.original,
            editLimitBytes = controller.editLimitBytes,
            editRejected = e.editRejected,
            decodedBytes = e.decodedBytes,
            conversionError = e.conversionError,
            pendingFile = e.pendingFile,
            library = l,
        )
    }.stateIn(immediate, SharingStarted.Eagerly, snapshot())

    private fun snapshot() = PublishState(
        draft = controller.draft.value,
        errors = controller.errors.value,
        summary = controller.summary.value,
        canSend = controller.canSend.value,
        result = controller.result.value,
        original = controller.original.value,
        editLimitBytes = controller.editLimitBytes,
        editRejected = controller.editRejected.value,
        decodedBytes = controller.decodedBytes.value,
        conversionError = controller.conversionError.value,
    )

    /** This workspace's Recent sends, newest last, as the library lists them. */
    val recentSends: StateFlow<List<LibraryRow>> = recallPool.all
        .map { all -> all.filter { it.workspaceId == recall.workspaceId }.map(::row) }
        .stateIn(immediate, SharingStarted.Eagerly, emptyList())

    val savedMessages: StateFlow<List<LibraryRow>> get() = saved.messages
    val namePrompt: StateFlow<NamePrompt?> get() = saved.prompt

    /** True when the draft has content that loading another message would replace. */
    val isDirty: Boolean get() = controller.isDirty

    /** Where the draft would be sent; the Publish tab's environment banner takes it straight from the window. */
    fun setTarget(t: PublishTarget?) = controller.setTarget(t)

    fun copyFrom(r: MessageRecord, editBinary: Boolean = false) = controller.copyFrom(r, editBinary)

    fun prepareRetainedClear(topic: String) = controller.prepareRetainedClear(topic)

    fun saveOriginal(r: MessageRecord) = payloadFiles.saveOriginal(r)

    override fun loadPayloadFile() = payloadFiles.load()

    override fun confirmPayloadFile() = payloadFiles.confirmReplace()

    override fun cancelPayloadFile() = payloadFiles.cancelReplace()

    override fun openLibrary(mode: LibraryMode) {
        if (mode == LibraryMode.SAVED) saved.refresh()
        library.value = mode
    }

    override fun saveDraftAs() = saved.openSave()

    fun closeLibrary() {
        library.value = null
    }

    /** Loads a Recent send into the draft and closes the library; false when its content was not kept. */
    fun loadRecent(id: String): Boolean {
        val draft = id.toLongOrNull()?.let(recall::get)?.draft
        val loaded = draft != null && controller.loadDraft(draft, controller.payloadTicket)
        closeLibrary()
        return loaded
    }

    fun loadSaved(id: String) {
        saved.load(id)
        closeLibrary()
    }

    fun renameSaved(id: String) = saved.openRename(id, saved.messages.value.firstOrNull { it.id == id }?.title.orEmpty())

    fun deleteSaved(id: String) = saved.delete(id)

    fun submitName(name: String) = saved.submit(name)

    fun cancelName() = saved.cancel()

    private fun row(e: RecallEntry): LibraryRow {
        val content = if (e.draft != null) "QoS ${e.qos.code}" else "Content exceeds recall limit"
        return LibraryRow(e.id.toString(), e.topic, "${e.outcome} · ${PreviewText.sizeLabel(e.bytes.toLong())} · $content", e.draft != null)
    }

    private companion object {
        const val NOTICE_BUFFER = 16
    }
}
