package app.mqttdiscover.ui.workspace

import app.mqttdiscover.workspace.WorkspaceId
import app.mqttdiscover.workspace.WorkspaceRuntime

/**
 * The screen state of every open workspace, kept by the window while its tab is not composed (D53). A workspace's
 * state lives until [retain] no longer lists it, so a closed workspace leaves nothing behind.
 */
class WorkspaceScreens {
    private val screens = HashMap<WorkspaceId, WorkspaceUiState>()

    fun of(workspace: WorkspaceRuntime): WorkspaceUiState = screens.getOrPut(workspace.id) { WorkspaceUiState(workspace) }

    /** Drops the screen state of every workspace not in [open]. */
    fun retain(open: Set<WorkspaceId>) {
        screens.keys.retainAll(open)
    }

    internal val size: Int get() = screens.size
}
