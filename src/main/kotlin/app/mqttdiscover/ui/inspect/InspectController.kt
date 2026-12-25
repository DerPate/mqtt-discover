package app.mqttdiscover.ui.inspect

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareJobs
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffText
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.grouped
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.payload.PayloadJobs
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.publish.PublisherController
import app.mqttdiscover.workspace.WorkspaceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * The inspected topic of one workspace: its search, view mode and folds, and the payload and compare jobs that
 * follow the selection. The search, mode and folds reset when another topic is inspected and stay when the same
 * topic comes back, for example after a tab switch.
 */
// InspectPane's InspectActions alone has 16 methods; one module implementing them is the point (D51), splitting it
// would make App assemble the actions again.
@Suppress("TooManyFunctions")
class InspectController(
    private val view: WorkspaceView,
    private val payloadJobs: PayloadJobs,
    private val compareJobs: CompareJobs,
    private val publisher: PublisherController,
    private val scope: CoroutineScope,
    private val showPublish: () -> Unit,
    private val openExport: (ExportScope) -> Unit,
    private val saveOriginal: (MessageRecord) -> Unit,
    /** Called on the UI thread. */
    private val notify: (String) -> Unit,
    private val copyText: (String) -> Unit = Clipboard::setText,
) : InspectActions {
    var query by mutableStateOf("")
        private set
    var viewMode by mutableStateOf(ViewMode.FORMATTED)
        private set
    val folds = JsonFoldState()

    private var inspectedPath: String? = null
    private var current: SelectionSnapshot? = null

    /**
     * Drives the payload and compare jobs from the selection until cancelled. App runs it while it is composed, so a
     * workspace in a background tab decodes nothing; the first selection seen is always shown.
     */
    suspend fun follow() {
        var last: SelectionSnapshot? = null
        var first = true
        view.revisions.map { it.selection }.distinctUntilChanged(::sameInspection).collect { s ->
            current = s
            val newPath = s?.path != inspectedPath
            if (newPath) {
                inspectedPath = s?.path
                query = ""
                viewMode = ViewMode.FORMATTED
                folds.reset()
            }
            if (first || newPath) payloadJobs.find(query)
            if (first || newPath || s?.selectionRevision != last?.selectionRevision) show(s)
            if (viewMode != ViewMode.CHANGES) {
                if (first || newPath) compareJobs.stop()
            } else if (first || s?.compareRevision != last?.compareRevision) {
                compare(s)
            }
            first = false
            last = s
        }
    }

    private fun sameInspection(a: SelectionSnapshot?, b: SelectionSnapshot?): Boolean =
        a?.path == b?.path && a?.selectionRevision == b?.selectionRevision && a?.compareRevision == b?.compareRevision

    private fun show(s: SelectionSnapshot?) = payloadJobs.show(s?.shown, viewMode, s?.selectionRevision ?: 0)

    private fun compare(s: SelectionSnapshot?) {
        val against = if (s?.base != null) CompareAgainst.BASE else CompareAgainst.PREVIOUS
        compareJobs.show(s?.shown, s?.compareWith, against, s?.compareRevision ?: 0)
    }

    private fun selection(): SelectionSnapshot? = view.revisions.value.selection

    override fun setMode(m: ViewMode) {
        viewMode = m
        val s = current ?: selection()
        show(s)
        if (m == ViewMode.CHANGES) compare(s) else compareJobs.stop()
    }

    override fun find(q: String) {
        query = q
        payloadJobs.find(q)
    }

    override fun wrap(wrap: RowWrap) = payloadJobs.wrap(wrap)

    override fun pin(id: Long) = view.pin(id)

    override fun followLatest() = view.followLatest()

    override fun setBase(id: Long) = view.setBase(id)

    override fun clearBase() = view.clearBase()

    override fun copyTopic() {
        val path = selection()?.path ?: return
        copyText(path)
        notify("Topic copied.")
    }

    override fun copyToPublisher(r: MessageRecord) {
        publisher.copyFrom(r, editBinary = true)
        showPublish()
    }

    override fun prepareRetainedClear(topic: String) {
        publisher.prepareRetainedClear(topic)
        showPublish()
    }

    override fun export() {
        val path = selection()?.path ?: return
        openExport(ExportScope.Topic(path))
    }

    override fun copyDiff() {
        val v = compareJobs.view.value as? CompareView.Ready ?: return
        scope.launch {
            withContext(Dispatchers.IO) { copyText(DiffText.render(v, ZoneId.systemDefault())) }
            withContext(Dispatchers.Main) { notify("Diff copied.") }
        }
    }

    override fun saveOriginal(r: MessageRecord) = saveOriginal.invoke(r)

    override fun copyAll() {
        val payload = selection()?.shown?.payload ?: return
        scope.launch {
            withContext(Dispatchers.IO) { copyText(payload.copyBytes().decodeToString()) }
            withContext(Dispatchers.Main) { notify("Copied ${payload.size.grouped()} bytes from the original payload.") }
        }
    }
}
