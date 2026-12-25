package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.ui.App
import app.mqttdiscover.ui.AppDocument
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.ProfilesDialogWindow
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.chooseTheme
import app.mqttdiscover.ui.connection.ConnectionBar
import app.mqttdiscover.ui.profiles.ConfigErrorBanner
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.TourController
import app.mqttdiscover.ui.tour.TourEnd
import app.mqttdiscover.ui.tour.TourOrigin
import app.mqttdiscover.ui.tour.TourOverlay
import app.mqttdiscover.workspace.OpenResult
import app.mqttdiscover.workspace.WorkspaceId
import app.mqttdiscover.workspace.WorkspaceRegistry
import app.mqttdiscover.workspace.WorkspaceRegistryState
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Workspace tabs (D34, design §3.4, mockup): one tab per open profile, each with its own connection, tree and
 * draft. Only the selected workspace is composed; the others keep receiving. Which tabs are open is kept in the
 * profile document, so they come back disconnected on the next start.
 */
@Composable
fun WorkspaceHost(
    graph: AppGraph,
    document: AppDocument,
    treeFraction: Float,
    onTreeFractionChange: (Float) -> Unit,
    startupNotice: String?,
    tour: TourController = remember { TourController() },
    profilesDialog: @Composable (ProfilesRequest, onClose: () -> Unit, onNotice: (String) -> Unit) -> Unit = { request, close, notice ->
        ProfilesDialogWindow(graph, document, null, close, notice, startWithImport = request == ProfilesRequest.IMPORT)
    },
) {
    val registry = graph.workspaces
    val tabs by registry.state.collectAsState()
    val profiles = document.doc.profiles
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf(startupNotice) }
    var pendingClose by remember { mutableStateOf<Pair<WorkspaceId, String>?>(null) }
    var profilesRequest by remember { mutableStateOf<ProfilesRequest?>(null) }

    fun store() = document.storeTabs(registry)

    fun open(p: EnvironmentProfile) {
        val full = registry.open(p.id) == OpenResult.CapacityReached
        notice = if (full) "Close a workspace before opening another. Four workspaces are already open." else null
        store()
    }

    fun close(id: WorkspaceId) {
        scope.launch {
            registry.close(id)
            store()
        }
    }

    fun takeTour() {
        registry.openSample()
        tour.start(TourOrigin.WELCOME)
    }

    WelcomeTourEnding(tour, registry, ::close) { profilesRequest = ProfilesRequest.EDIT }

    fun requestClose(tab: WorkspaceTab) {
        val runtime = registry.get(tab.id) ?: return
        val message = closeWorkspaceMessage(tab, runtime.publisher.isDirty)
        if (message == null) close(tab.id) else pendingClose = tab.id to message
    }

    LaunchedEffect(profiles) {
        registry.updateProfiles(profiles.map { it.id })
        graph.profileNames = profiles.associate { it.id to it.name }
    }
    LaunchedEffect(Unit) { store() }
    LoadRunEffects(graph, profiles, ::store)
    LaunchedEffect(notice) {
        delay(NOTICE_MILLIS)
        notice = null
    }

    TourOverlay(tour) {
        Column(Modifier.fillMaxSize().background(Tokens.bg)) {
            val tabStates = tabsOf(registry, tabs, profiles + TourSample.profile)
            WorkspaceTabs(
                tabStates,
                tabs.selected,
                onSelect = {
                    registry.select(it)
                    store()
                },
                onClose = { id -> tabStates.firstOrNull { it.id == id }?.let(::requestClose) },
                profiles = profiles,
                onOpen = ::open,
            )
            pendingClose?.let { (id, message) ->
                CloseConfirm(message, onCancel = { pendingClose = null }) {
                    pendingClose = null
                    close(id)
                }
            }
            notice?.let { Hint(it, Tokens.muted) }
            val workspace = tabs.selected?.let(registry::get)
            if (workspace != null && workspace.id !in tabs.closing) {
                key(workspace.id) { App(graph, workspace, document, treeFraction, onTreeFractionChange, ::open) }
            } else {
                NoWorkspace(
                    graph,
                    document,
                    ::open,
                    onProfiles = { profilesRequest = it },
                    onTakeTour = ::takeTour,
                    onNotice = { notice = it },
                )
            }
        }
    }

    profilesRequest?.let { request -> profilesDialog(request, { profilesRequest = null }, { notice = it }) }
}

/** The sample workspace exists only for a tour from the welcome card; it goes when that tour ends (D45). */
@Composable
private fun WelcomeTourEnding(
    tour: TourController,
    registry: WorkspaceRegistry,
    close: (WorkspaceId) -> Unit,
    onCreateProfile: () -> Unit,
) {
    SideEffect {
        tour.onEnd = { origin, end ->
            if (origin == TourOrigin.WELCOME) {
                registry.state.value.descriptors.filter { it.profileId == TourSample.PROFILE_ID }.forEach { close(it.id) }
                if (end == TourEnd.CREATE_PROFILE) onCreateProfile()
            }
        }
    }
}

/** "Close this workspace and …?" under the tabs; nothing is closed until Close. */
@Composable
private fun CloseConfirm(message: String, onCancel: () -> Unit, onClose: () -> Unit) {
    Row(
        Modifier.background(Tokens.hover).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.weight(1f))
        ToolButton("Cancel", onCancel)
        ToolButton("Close", onClose, primary = true)
    }
}

/** Load runs only (`-Dmqttdiscover.autoconnect`, `-Dmqttdiscover.cycleTabs`): connect every tab and rotate the selection. */
@Composable
private fun LoadRunEffects(graph: AppGraph, profiles: List<EnvironmentProfile>, store: () -> Unit) {
    if (graph.autoConnect) LaunchedEffect(Unit) { connectAll(graph, profiles) }
    graph.cycleTabsSeconds?.let { seconds -> LaunchedEffect(seconds) { cycleTabs(graph, seconds, store) } }
}

private fun connectAll(graph: AppGraph, profiles: List<EnvironmentProfile>) {
    for (d in graph.workspaces.state.value.descriptors) {
        val profile = profiles.firstOrNull { it.id == d.profileId } ?: continue
        graph.workspaces.get(d.id)?.initializeProfile(profile, connect = true)
    }
}

private suspend fun cycleTabs(graph: AppGraph, seconds: Long, store: () -> Unit) {
    while (true) {
        delay(seconds * MILLIS_PER_SECOND)
        val state = graph.workspaces.state.value
        val ids = state.descriptors.map { it.id }
        if (ids.size > 1) {
            graph.workspaces.select(ids[(ids.indexOf(state.selected) + 1) % ids.size])
            store()
        }
    }
}

private const val MILLIS_PER_SECOND = 1_000L

/** Remembers which tabs are open and selected, so they come back on the next start (D34). */
private fun AppDocument.storeTabs(registry: WorkspaceRegistry) {
    val state = registry.state.value
    doc = doc.copy(
        workspaces = state.descriptors.filterNot { it.profileId == TourSample.PROFILE_ID },
        selectedWorkspaceId = state.selected,
        lastActiveProfileId = state.selected?.let(registry::get)?.profileId ?: doc.lastActiveProfileId,
    )
}

@Composable
private fun tabsOf(registry: WorkspaceRegistry, tabs: WorkspaceRegistryState, profiles: List<EnvironmentProfile>): List<WorkspaceTab> =
    tabs.descriptors.mapNotNull { d -> registry.get(d.id)?.let { d to it } }.map { (d, runtime) ->
        key(d.id) { tabOf(runtime, profiles.firstOrNull { it.id == d.profileId }?.name ?: d.profileId, d.id in tabs.closing) }
    }

/** One tab's label state; its connection state is followed while the tab exists. */
@Composable
private fun tabOf(runtime: WorkspaceRuntime, name: String, closing: Boolean): WorkspaceTab {
    val state by runtime.connections.state.collectAsState()
    return WorkspaceTab(runtime.id, name, state, closing)
}

/** No tab open: the connection bar still opens a profile or edits profiles; a broken profile file is offered for repair. */
@Composable
private fun NoWorkspace(
    graph: AppGraph,
    document: AppDocument,
    onOpen: (EnvironmentProfile) -> Unit,
    onProfiles: (ProfilesRequest) -> Unit,
    onTakeTour: () -> Unit,
    onNotice: (String) -> Unit,
) {
    (document.loadResult as? ProfileLoadResult.Unsupported)?.let { Text(it.message, color = Tokens.err) }
    (document.loadResult as? ProfileLoadResult.Malformed)?.let { bad ->
        ConfigErrorBanner(bad.message) {
            try {
                graph.settingsStore.quarantineBrokenFile()
                document.loadResult = ProfileLoadResult.NotFound
            } catch (e: IOException) {
                onNotice("The file could not be moved: ${e.message}")
            }
        }
    }
    ConnectionBar(
        document.doc.profiles,
        null,
        ConnectionState.Disconnected,
        onOpen,
        {},
        {},
        { if (document.loadResult !is ProfileLoadResult.Unsupported) onProfiles(ProfilesRequest.EDIT) },
        onAbout = null,
        onPickTheme = { document.chooseTheme(it, graph.settingsStore) },
    )
    val firstStart = document.doc.profiles.isEmpty() &&
        document.loadResult.let { it !is ProfileLoadResult.Malformed && it !is ProfileLoadResult.Unsupported }
    if (firstStart) {
        WelcomeCard(
            onCreateProfile = { onProfiles(ProfilesRequest.EDIT) },
            onTakeTour = onTakeTour,
            onImport = { onProfiles(ProfilesRequest.IMPORT) },
        )
    }
}

/** What the window's profile dialog opens for: editing, or straight into Import… from the welcome card (D45). */
enum class ProfilesRequest { EDIT, IMPORT }

private const val NOTICE_MILLIS = 6_000L

/** Text for saved tabs whose profile is gone; they are not reopened (design §3.4). */
fun missingWorkspacesNotice(missing: List<String>): String? = when (missing.size) {
    0 -> null
    1 -> "A saved workspace was not reopened because its profile no longer exists."
    else -> "${missing.size} saved workspaces were not reopened because their profiles no longer exist."
}
