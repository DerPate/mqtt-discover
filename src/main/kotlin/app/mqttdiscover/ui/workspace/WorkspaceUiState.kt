package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.ui.RightTab
import app.mqttdiscover.ui.export.ExportController
import app.mqttdiscover.ui.inspect.InspectController
import app.mqttdiscover.ui.saveFile
import app.mqttdiscover.ui.tree.TreeActions
import app.mqttdiscover.ui.tree.TreeColumnsState
import app.mqttdiscover.ui.tree.TreeSelection
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** Screen state retained while this workspace's composables are absent. */
class WorkspaceUiState(workspace: WorkspaceRuntime) {
    val selection = TreeSelection()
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

    /** The inspected topic: its search, view mode, JSON folds (D49) and payload and compare jobs. */
    val inspector = InspectController(
        view = workspace.view,
        payloadJobs = workspace.payloadJobs,
        compareJobs = workspace.compareJobs,
        publishing = workspace.publishing,
        scope = workspace.scope,
        showPublish = { rightTab = RightTab.PUBLISH },
        openExport = exports::open,
        saveOriginal = workspace.publishing::saveOriginal,
        notify = { notice = it },
    )

    private val runtime = workspace

    /** The tree's menu actions and its Clear retained dialog, kept while another tab is shown. */
    val tree = TreeActions(workspace.stateOwner, workspace.retainedClear, workspace.scope + Dispatchers.Main) { notice = it }

    /** The tree's Clear: empties the workspace's topics, history and selection. */
    fun clearWorkspace() {
        runtime.clearWorkspace()
        selection.clear()
        notice = "Workspace cleared. Counters and history start from zero."
    }

    init {
        // A new connection generation starts with nothing selected.
        workspace.scope.launch(start = CoroutineStart.UNDISPATCHED) { workspace.connections.workspaceResets.collect { selection.clear() } }
        // Publishing keeps its notices until they are collected here, so one raised in a background tab still shows.
        workspace.scope.launch(Dispatchers.Main) { workspace.publishing.notices.collect { notice = it } }
    }
}
