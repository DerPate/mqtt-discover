package app.mqttdiscover.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.publisher.SavedMessageException
import app.mqttdiscover.publisher.deleteProfile
import app.mqttdiscover.ui.profiles.ProfilesDialogContent
import app.mqttdiscover.ui.profiles.ProfilesDialogState
import java.io.IOException

/**
 * "Edit profiles…" for the selected workspace or, with no workspace open, for the window. Profiles that a workspace
 * has open cannot be deleted; saving updates every open workspace without reconnecting any of them.
 */
@Composable
internal fun ProfilesDialogWindow(
    graph: AppGraph,
    document: AppDocument,
    activeId: String?,
    onClose: () -> Unit,
    onNotice: (String) -> Unit,
    startWithImport: Boolean = false,
) {
    DialogWindow(
        onCloseRequest = onClose,
        title = "Environment profiles",
        state = rememberDialogState(size = dialogSize(DpSize(900.dp, 760.dp))),
    ) {
        val dialogState = remember {
            val open = graph.workspaces.state.value.descriptors.map { it.profileId }.toSet()
            ProfilesDialogState(document.doc.profiles, activeId, graph.tlsLoader, openProfileIds = open)
        }
        ProfilesDialogContent(
            dialogState,
            graph.settingsStore.file,
            ::pickFile,
            onCancel = onClose,
            onSave = { profiles ->
                document.saveProfiles(graph, profiles, activeId)?.let {
                    onNotice(it)
                    if (!it.startsWith(NOT_SAVED)) onClose()
                }
            },
            chooseImport = { openFile("Import profiles") },
            chooseExport = { saveFile(it, "Export profiles") },
            startWithImport = startWithImport,
        )
    }
}

private const val NOT_SAVED = "Profiles could not be saved"

/** Writes [profiles] and tells every open workspace; returns the notice to show, or null when nothing was written. */
internal fun AppDocument.saveProfiles(graph: AppGraph, profiles: List<EnvironmentProfile>, activeId: String?): String? {
    if (loadResult is ProfileLoadResult.Unsupported) return null
    val before = doc.profiles.associateBy { it.id }
    val selected = activeId?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id
    val kept = profiles.map { it.id }.toSet()
    val next = doc.copy(
        profiles = profiles,
        lastActiveProfileId = selected,
        treeLayouts = doc.treeLayouts?.filterKeys { it in kept }?.takeIf { it.isNotEmpty() },
    )
    try {
        if (!writable) {
            graph.settingsStore.quarantineBrokenFile()
            loadResult = ProfileLoadResult.NotFound
        }
        graph.settingsStore.save(next)
    } catch (e: IOException) {
        return "$NOT_SAVED: ${e.message}"
    }
    doc = next
    val messagesProblem = deleteRemovedMessages(graph, before.keys, profiles)
    graph.workspaces.updateProfiles(profiles.map { it.id })
    graph.profileNames = profiles.associate { it.id to it.name }
    val changedWhileConnected = notifyWorkspaces(graph, before, profiles, activeId)
    val notice = changedWhileConnected?.let { "Profiles saved. Changes to ${it.name} apply after you reconnect." } ?: "Profiles saved."
    return messagesProblem?.let { "Profiles saved. Saved messages of removed profiles could not be deleted: $it" } ?: notice
}

/**
 * Saved messages belong to their profile and go with it (user decision 2026-12-05, D37). The profiles are already
 * written, so a failure here is reported, never thrown; returns its message or null.
 */
private fun deleteRemovedMessages(graph: AppGraph, before: Set<String>, profiles: List<EnvironmentProfile>): String? {
    val kept = profiles.map { it.id }.toSet()
    return try {
        before.filterNot { it in kept }.forEach(graph.savedMessages::deleteProfile)
        null
    } catch (e: SavedMessageException) {
        e.message
    }
}

/** Tells each open workspace about its profile's new settings; returns the selected one if it changed while connected. */
private fun notifyWorkspaces(
    graph: AppGraph,
    before: Map<String, EnvironmentProfile>,
    profiles: List<EnvironmentProfile>,
    activeId: String?,
): EnvironmentProfile? {
    var changed: EnvironmentProfile? = null
    for (descriptor in graph.workspaces.state.value.descriptors) {
        val runtime = graph.workspaces.get(descriptor.id) ?: continue
        val old = before[descriptor.profileId]
        val new = profiles.firstOrNull { it.id == descriptor.profileId }
        val state = runtime.connections.state.value
        val idle = state == ConnectionState.Disconnected || state is ConnectionState.Error
        runtime.ui.session.onSaved(old, new, idle = idle)
        val editedWhileConnected = old != null && new != old && !idle
        if (descriptor.profileId == activeId && editedWhileConnected) changed = new
    }
    return changed
}
