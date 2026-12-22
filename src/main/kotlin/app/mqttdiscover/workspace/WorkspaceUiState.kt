package app.mqttdiscover.workspace

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.ui.ProfileSessionController
import app.mqttdiscover.ui.RightTab
import app.mqttdiscover.ui.export.ExportController
import app.mqttdiscover.ui.inspect.JsonFoldState
import app.mqttdiscover.ui.openPayloadFile
import app.mqttdiscover.ui.publish.LibraryMode
import app.mqttdiscover.ui.publish.PayloadFileController
import app.mqttdiscover.ui.publish.SavedMessagesController
import app.mqttdiscover.ui.saveFile
import app.mqttdiscover.ui.tree.TreeColumnsState
import app.mqttdiscover.ui.tree.TreeSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Screen state retained while this workspace's composables are absent. */
class WorkspaceUiState internal constructor(workspace: WorkspaceRuntime) {
    val selection = TreeSelection()
    var query by mutableStateOf("")
    var viewMode by mutableStateOf(ViewMode.FORMATTED)
    var rightTab by mutableStateOf(RightTab.INSPECT)
    var notice by mutableStateOf<String?>(null)

    /** The topic tree folded to its rail (D44). */
    var treeFolded by mutableStateOf(false)

    /** Tree columns and Topic width (D47). */
    val treeColumns = TreeColumnsState()

    /** The tree's scroll position, kept while it is folded to its rail. */
    val treeListState = LazyListState()

    /** History folded by the user, or null to fold automatically in a narrow Inspect (D44). */
    var historyFolded by mutableStateOf<Boolean?>(null)

    /** Metadata opened or closed by the user, or null to follow the window height (D44). */
    var metadataOpen by mutableStateOf<Boolean?>(null)

    /** What is folded in the inspected topic's JSON (D49). */
    val jsonFolds = JsonFoldState()

    /** Recent sends or Saved messages dialog, when open. */
    var library by mutableStateOf<LibraryMode?>(null)
    val session = ProfileSessionController(workspace.subscriptions::load)
    val exports = ExportController(
        startExport = workspace.exporter::start,
        scope = workspace.scope,
        count = { target ->
            workspace.stateOwner.withState {
                when (target) {
                    is ExportScope.Topic -> history.forTopic(target.path).size
                    is ExportScope.Subtree -> history.recordsUnder(target.path).size
                }
            }
        },
        chooseFile = { withContext(Dispatchers.Main) { saveFile(it) } },
    )
    val payloadFiles = PayloadFileController(
        publisher = workspace.publisher,
        files = workspace.payloadFiles,
        scope = workspace.scope,
        maxBytes = workspace.limits.maxPayloadBytes,
        localIntent = workspace::localIntent,
        isCurrent = workspace::isCurrent,
        chooseLoad = { withContext(Dispatchers.Main) { openPayloadFile() } },
        chooseSave = { withContext(Dispatchers.Main) { saveFile(it, "Save original payload") } },
        notify = { notice = it },
    )
    val savedMessages = SavedMessagesController(
        store = workspace.graph.savedMessages,
        publisher = workspace.publisher,
        scope = workspace.scope,
        profile = { workspace.profileId to (workspace.graph.profileNames[workspace.profileId] ?: workspace.profileId) },
        notify = { notice = it },
    )
    private var inspectedPath: String? = null

    /** Re-entering the same topic after a tab change preserves its search, view mode and folds. */
    fun onInspectionPath(path: String?) {
        if (inspectedPath == path) return
        inspectedPath = path
        query = ""
        viewMode = ViewMode.FORMATTED
        jsonFolds.reset()
    }
}
