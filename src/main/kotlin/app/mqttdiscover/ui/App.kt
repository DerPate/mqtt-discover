package app.mqttdiscover.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import app.mqttdiscover.AppGraph
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffText
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.grouped
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.export.ExportSource
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SecretKind
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.ui.about.AboutDialogContent
import app.mqttdiscover.ui.about.AboutInfo
import app.mqttdiscover.ui.about.LicenseEntry
import app.mqttdiscover.ui.about.LicensesContent
import app.mqttdiscover.ui.about.ThirdPartyLicenses
import app.mqttdiscover.ui.connection.ConnectionBar
import app.mqttdiscover.ui.export.ExportController
import app.mqttdiscover.ui.export.ExportDialogContent
import app.mqttdiscover.ui.export.ExportStatusLine
import app.mqttdiscover.ui.export.ExportUiState
import app.mqttdiscover.ui.inspect.Clipboard
import app.mqttdiscover.ui.inspect.InspectActions
import app.mqttdiscover.ui.inspect.InspectPane
import app.mqttdiscover.ui.profiles.ConfigErrorBanner
import app.mqttdiscover.ui.profiles.FileField
import app.mqttdiscover.ui.profiles.PasswordPromptContent
import app.mqttdiscover.ui.profiles.ProfilesDialogContent
import app.mqttdiscover.ui.profiles.ProfilesDialogState
import app.mqttdiscover.ui.publish.PublishActions
import app.mqttdiscover.ui.publish.PublishPane
import app.mqttdiscover.ui.publish.PublishUiState
import app.mqttdiscover.ui.status.BatchSegment
import app.mqttdiscover.ui.status.StatusStrip
import app.mqttdiscover.ui.subscriptions.SubscriptionStrip
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tree.ClearRetainedDialogContent
import app.mqttdiscover.ui.tree.TreeActions
import app.mqttdiscover.ui.tree.TreeExportEntry
import app.mqttdiscover.ui.tree.TreeMenu
import app.mqttdiscover.ui.tree.TreePane
import app.mqttdiscover.ui.tree.TreeSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

private val NOTICE_DURATION = 6.seconds

/** Holds the profiles document and whether it may be written back (never over a file that failed to load). */
class AppDocument(initial: ProfileLoadResult) {
    var loadResult by mutableStateOf(initial)
    var doc by mutableStateOf(
        (initial as? ProfileLoadResult.Loaded)?.doc ?: ProfilesDocument(profiles = emptyList(), lastActiveProfileId = null),
    )
    val writable: Boolean get() = loadResult !is ProfileLoadResult.Malformed
}

@Composable
fun App(graph: AppGraph, document: AppDocument, treeFraction: Float, onTreeFractionChange: (Float) -> Unit) {
    val state by graph.connections.state.collectAsState()
    val subs by graph.subscriptions.subscriptions.collectAsState()
    val revision by graph.uiBridge.revisions.collectAsState()
    val selection = remember { TreeSelection() }
    val nowNanos by produceState(System.nanoTime()) {
        while (true) {
            delay(100)
            value = System.nanoTime()
        }
    }
    var flushed by remember { mutableStateOf(false) }
    LaunchedEffect(revision.revision) {
        withFrameNanos { }
        graph.uiBridge.reportDisplayed(revision.revision, System.nanoTime())
        flushed = true
        withFrameNanos { }
        flushed = false
    }
    if (graph.reportPath != null) {
        LaunchedEffect(Unit) { while (true) withFrameNanos { graph.frames.onFrame() } }
    }
    var notice by remember { mutableStateOf<String?>(null) }
    val payloadView by graph.payloadJobs.view.collectAsState()
    val payloadSearch by graph.payloadJobs.search.collectAsState()
    val compareView by graph.compareJobs.view.collectAsState()
    val inspected = revision.selection
    var viewMode by remember { mutableStateOf(ViewMode.FORMATTED) }
    var rightTab by remember { mutableStateOf(RightTab.INSPECT) }
    val uiScope = rememberCoroutineScope()
    val treeActions = remember(graph) { TreeActions(graph.stateOwner, graph.retainedClear, uiScope) { notice = it } }
    val clearBatch by graph.retainedClear.batch.collectAsState()
    val exports = remember(graph) {
        ExportController(
            startExport = graph.exporter::start,
            scope = uiScope,
            count = { s ->
                graph.stateOwner.withState {
                    when (s) {
                        is ExportScope.Topic -> history.forTopic(s.path).size
                        is ExportScope.Subtree -> history.recordsUnder(s.path).size
                    }
                }
            },
            chooseFile = ::saveFile,
        )
    }
    val exportState by exports.state.collectAsState()
    // Unknown while the menu's scope is still being computed; both entries stay disabled until it is known.
    val hasTopics = (treeActions.menuTopics ?: 0) > 0
    LaunchedEffect(revision.generation) { selection.clear() }
    LaunchedEffect(inspected?.path) {
        viewMode = ViewMode.FORMATTED
        graph.payloadJobs.find("")
    }
    LaunchedEffect(inspected?.path, inspected?.selectionRevision, viewMode) {
        graph.payloadJobs.show(inspected?.shown, viewMode, inspected?.selectionRevision ?: 0)
    }
    LaunchedEffect(inspected?.path, viewMode) { if (viewMode != ViewMode.CHANGES) graph.compareJobs.stop() }
    LaunchedEffect(inspected?.path, inspected?.compareRevision, viewMode) {
        if (viewMode != ViewMode.CHANGES) return@LaunchedEffect
        val s = inspected
        val against = if (s?.base != null) CompareAgainst.BASE else CompareAgainst.PREVIOUS
        graph.compareJobs.show(s?.shown, s?.compareWith, against, s?.compareRevision ?: 0)
    }
    val inspectActions = remember(graph) {
        object : InspectActions {
            override fun copyTopic() {
                val path = graph.uiBridge.revisions.value.selection?.path ?: return
                Clipboard.setText(path)
                notice = "Topic copied."
            }
            override fun copyToPublisher(r: MessageRecord) {
                graph.publisher.copyFrom(r)
                rightTab = RightTab.PUBLISH
            }
            override fun prepareRetainedClear(topic: String) {
                graph.publisher.prepareRetainedClear(topic)
                rightTab = RightTab.PUBLISH
            }
            override fun pin(id: Long) {
                graph.stateOwner.pin(id)
                graph.uiBridge.refresh()
            }
            override fun followLatest() {
                graph.stateOwner.followLatest()
                graph.uiBridge.refresh()
            }
            override fun setMode(m: ViewMode) {
                viewMode = m
            }
            override fun find(q: String) = graph.payloadJobs.find(q)
            override fun setBase(id: Long) {
                graph.stateOwner.setBase(id)
                graph.uiBridge.refresh()
            }
            override fun clearBase() {
                graph.stateOwner.clearBase()
                graph.uiBridge.refresh()
            }
            override fun export() {
                val path = graph.uiBridge.revisions.value.selection?.path ?: return
                exports.open(ExportScope.Topic(path))
            }
            override fun copyDiff() {
                val v = graph.compareJobs.view.value as? CompareView.Ready ?: return
                uiScope.launch {
                    withContext(Dispatchers.IO) { Clipboard.setText(DiffText.render(v, java.time.ZoneId.systemDefault())) }
                    notice = "Diff copied."
                }
            }
            override fun copyAll() {
                val payload = graph.uiBridge.revisions.value.selection?.shown?.payload ?: return
                uiScope.launch {
                    withContext(Dispatchers.IO) { Clipboard.setText(payload.copyBytes().decodeToString()) }
                    notice = "Copied ${payload.size.grouped()} bytes from the original payload."
                }
            }
        }
    }
    var editingProfiles by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var aboutNote by remember { mutableStateOf<String?>(null) }
    var licensesOpen by remember { mutableStateOf(false) }
    val doc = document.doc
    val active = doc.profiles.firstOrNull { it.id == doc.lastActiveProfileId } ?: doc.profiles.firstOrNull()

    val session = remember(graph) { ProfileSessionController(graph.subscriptions::load) }
    LaunchedEffect(active?.id) {
        session.onActiveProfileChanged(active?.id)
        graph.subscriptions.load(active?.subscriptions.orEmpty())
    }
    LaunchedEffect(Unit) { if (graph.autoConnect) active?.let(graph.connections::connect) }
    LaunchedEffect(doc.profiles) { graph.profileNames = doc.profiles.associate { it.id to it.name } }
    val publishTarget = publishTarget(active, state)
    LaunchedEffect(publishTarget) { graph.publisher.setTarget(publishTarget) }
    val publishActions = remember(graph) {
        object : PublishActions {
            override fun edit(transform: (PublisherDraft) -> PublisherDraft) = graph.publisher.edit(transform)
            override fun send() = graph.publisher.send()
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_DURATION)
            notice = null
        }
    }

    fun select(p: EnvironmentProfile) {
        if (p.id == active?.id) return
        if (state !is ConnectionState.Disconnected && state !is ConnectionState.Error) graph.connections.switchTo(p)
        document.doc = doc.copy(lastActiveProfileId = p.id)
    }

    fun save(profiles: List<EnvironmentProfile>) {
        val activeId = active?.id?.takeIf { id -> profiles.any { it.id == id } } ?: profiles.firstOrNull()?.id
        val next = doc.copy(profiles = profiles, lastActiveProfileId = activeId)
        try {
            if (!document.writable) {
                graph.profileStore.quarantineBrokenFile()
                document.loadResult = ProfileLoadResult.NotFound
            }
            graph.profileStore.save(next)
        } catch (e: IOException) {
            notice = "Profiles could not be saved: ${e.message}"
            return
        }
        document.doc = next
        editingProfiles = false
        val edited = profiles.firstOrNull { it.id == active?.id }
        notice = if (active != null && edited != active && state !is ConnectionState.Disconnected) {
            "Profiles saved. Changes to ${edited?.name ?: active.name} apply after you reconnect."
        } else {
            "Profiles saved."
        }
        session.onSaved(active, edited, idle = state is ConnectionState.Disconnected || state is ConnectionState.Error)
    }

    Column(Modifier.fillMaxSize()) {
        (document.loadResult as? ProfileLoadResult.Malformed)?.let { bad ->
            ConfigErrorBanner(bad.message) {
                try {
                    graph.profileStore.quarantineBrokenFile()
                    document.loadResult = ProfileLoadResult.NotFound
                    document.doc = ProfilesDocument(profiles = emptyList(), lastActiveProfileId = null)
                } catch (e: IOException) {
                    notice = "The file could not be moved: ${e.message}"
                }
            }
        }
        AppWindowContent(
            topBar = {
                ConnectionBar(
                    profiles = doc.profiles,
                    active = active,
                    state = state,
                    onSelectProfile = ::select,
                    onConnect = {
                        active?.let {
                            session.beforeExplicitConnect(it)
                            graph.connections.connect(it)
                        }
                    },
                    onDisconnect = graph.connections::disconnect,
                    onEditProfiles = { editingProfiles = true },
                    onAbout = { aboutOpen = true },
                )
            },
            subscriptions = { SubscriptionStrip(subs, graph.subscriptions::add, graph.subscriptions::remove) },
            left = {
                TreePane(
                    revision = revision,
                    selectedPath = selection.anchor,
                    nowNanos = nowNanos,
                    onToggle = { path, expand ->
                        graph.stateOwner.setExpanded(path, expand)
                        graph.uiBridge.refresh()
                    },
                    onSelect = {
                        graph.stateOwner.select(it)
                        graph.uiBridge.refresh()
                    },
                    onCollapseAll = {
                        graph.stateOwner.collapseAll()
                        graph.uiBridge.refresh()
                    },
                    onClear = {
                        graph.stateOwner.clearWorkspace()
                        selection.clear()
                        graph.uiBridge.refresh()
                        notice = "Workspace cleared. Counters and history start from zero."
                    },
                    menu = TreeMenu(
                        selection = selection,
                        canClear = state is ConnectionState.Connected && clearBatch !is ClearBatch.Running && hasTopics,
                        onClearRetained = { treeActions.clearRetained(selection.selected) },
                        onCopyLatest = { treeActions.copyLatest(selection.selected) },
                        hint = treeActions.hint,
                        onOpen = { treeActions.openMenu(selection.selected) },
                        canCopy = hasTopics,
                        export = TreeExportEntry(
                            if (treeActions.menuExport is ExportScope.Topic) "Export messages…" else "Export subtree…",
                            enabled = treeActions.menuExport != null && hasTopics,
                        ) { treeActions.menuExport?.let(exports::open) },
                    ),
                )
            },
            right = {
                RightPane(
                    tab = rightTab,
                    onTab = { rightTab = it },
                    inspect = {
                        InspectPane(
                            selection = inspected,
                            view = payloadView,
                            search = payloadSearch,
                            version = (state as? ConnectionState.Connected)?.version ?: active?.version ?: MqttVersion.V5,
                            connected = state is ConnectionState.Connected,
                            actions = inspectActions,
                            compare = compareView,
                            mode = viewMode,
                        )
                    },
                    publish = {
                        val p = graph.publisher
                        PublishPane(
                            PublishUiState(
                                draft = p.draft.collectAsState().value,
                                errors = p.errors.collectAsState().value,
                                summary = p.summary.collectAsState().value,
                                canSend = p.canSend.collectAsState().value,
                                result = p.result.collectAsState().value,
                                target = publishTarget,
                                original = p.original.collectAsState().value,
                                editLimitBytes = graph.limits.editLimitBytes,
                                editRejected = p.editRejected.collectAsState().value,
                            ),
                            publishActions,
                        )
                    },
                )
            },
            status = {
                StatusStrip(
                    revision.status,
                    graph.limits.flushIntervalMs,
                    flushed,
                    listOfNotNull(graph.loggingWarning),
                    export = {
                        ExportStatusLine(
                            exportState,
                            onCancel = exports::cancel,
                            onShowFolder = { (exportState as? ExportUiState.Finished)?.file?.let { showInFolder(it) { notice = it } } },
                            onDismiss = exports::dismiss,
                        )
                    },
                    batch = clearBatch?.let { b ->
                        val retry = (b as? ClearBatch.Finished)?.takeIf {
                            (state as? ConnectionState.Connected)?.profileId == it.target.profileId
                        }
                        BatchSegment(
                            b,
                            graph.retainedClear::stop,
                            retry?.let { f ->
                                { treeActions.retry(f) }
                            },
                            graph.retainedClear::dismiss,
                        )
                    },
                )
                notice?.let {
                    Text(
                        it,
                        color = Tokens.text,
                        fontSize = Tokens.hintSize,
                        fontFamily = Tokens.uiFont,
                        modifier = Modifier.align(Alignment.CenterEnd).background(Tokens.panel).padding(horizontal = 12.dp),
                    )
                }
            },
            initialTreeFraction = treeFraction,
            onTreeFractionChange = onTreeFractionChange,
        )
    }

    (exportState as? ExportUiState.Dialog)?.let { d ->
        val source = active?.let(ExportSource::of)
        DialogWindow(
            onCloseRequest = exports::dismiss,
            title = "Export history",
            state = rememberDialogState(size = DpSize(580.dp, 460.dp)),
        ) {
            ExportDialogContent(
                d,
                source,
                fileName = { mode -> exports.fileName(mode, source).orEmpty() },
                onSave = { mode -> exports.start(mode, source, graph.uiBridge.revisions.value.status) },
                onCancel = exports::dismiss,
            )
        }
    }

    if (editingProfiles) {
        DialogWindow(
            onCloseRequest = { editingProfiles = false },
            title = "Environment profiles",
            state = rememberDialogState(size = DpSize(900.dp, 760.dp)),
        ) {
            val dialogState = remember { ProfilesDialogState(doc.profiles, active?.id, graph.tlsLoader) }
            ProfilesDialogContent(dialogState, graph.profileStore.file, ::pickFile, onCancel = { editingProfiles = false }, onSave = ::save)
        }
    }

    if (aboutOpen) {
        DialogWindow(
            onCloseRequest = {
                aboutOpen = false
                aboutNote = null
            },
            title = "About MQTT Discover",
            state = rememberDialogState(size = DpSize(580.dp, 720.dp)),
        ) {
            val info = remember { AboutInfo.current(graph.profileStore.file.parent, ConfigLocation.logDirectory()) }
            AboutDialogContent(
                info = info,
                note = aboutNote,
                onCopy = {
                    Clipboard.setText(info.asText())
                    aboutNote = "Build information copied."
                },
                onOpenFolder = { dir ->
                    uiScope.launch {
                        aboutNote = withContext(Dispatchers.IO) {
                            try {
                                Desktop.getDesktop().open(dir.toFile())
                                null
                            } catch (e: Exception) {
                                // Desktop.open throws IllegalArgumentException for a missing folder and UnsupportedOperationException without a desktop.
                                "$dir could not be opened: ${e.message}"
                            }
                        }
                    }
                },
                onShowLicenses = { licensesOpen = true },
                onClose = {
                    aboutOpen = false
                    aboutNote = null
                },
            )
        }
    }

    treeActions.dialog?.let { d ->
        DialogWindow(
            onCloseRequest = treeActions::cancel,
            title = "Clear retained messages",
            state = rememberDialogState(size = DpSize(560.dp, 480.dp)),
        ) {
            // Reads `state`, so the dialog re-evaluates when the connection changes while it is open.
            val current = state is ConnectionState.Connected && graph.retainedClear.isCurrent(d.target)
            ClearRetainedDialogContent(d.topics, d.belowSelected, d.target.profileName, current, treeActions::confirm, treeActions::cancel)
        }
    }

    if (licensesOpen) {
        DialogWindow(
            onCloseRequest = { licensesOpen = false },
            title = "Third-party licenses",
            state = rememberDialogState(size = DpSize(760.dp, 640.dp)),
        ) {
            val entries by produceState(emptyList<LicenseEntry>()) { value = withContext(Dispatchers.IO) { ThirdPartyLicenses.load() } }
            LicensesContent(entries, onClose = { licensesOpen = false })
        }
    }

    (state as? ConnectionState.SecretRequired)?.let { prompt ->
        val profile = doc.profiles.firstOrNull { it.id == prompt.profileId }
        DialogWindow(
            onCloseRequest = graph.connections::cancelSecretPrompt,
            title = "Password",
            state = rememberDialogState(size = DpSize(440.dp, 240.dp)),
            resizable = false,
        ) {
            PasswordPromptContent(
                fileName = prompt.file?.fileName?.toString() ?: profile?.username.orEmpty(),
                profileName = profile?.name.orEmpty(),
                error = prompt.error,
                onSubmit = { graph.connections.provideSecret(prompt.profileId, prompt.kind, it) },
                onCancel = graph.connections::cancelSecretPrompt,
                emptyMessage = when (prompt.kind) {
                    SecretKind.BUNDLE_PASSWORD -> "Enter the bundle password."
                    SecretKind.KEY_PASSWORD -> "Enter the key password."
                    SecretKind.USERNAME_PASSWORD -> "Enter the password."
                },
            )
        }
    }
}

/** Native save dialog for an export (D33); null when it is closed without a file. */
private fun saveFile(suggested: String): Path? {
    val dialog = FileDialog(null as Frame?, "Save export", FileDialog.SAVE).apply {
        file = suggested
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val file = dialog.file ?: return null
    return Path.of(dir, file)
}

private fun showInFolder(file: Path, onError: (String) -> Unit) {
    try {
        Desktop.getDesktop().open(file.toAbsolutePath().parent.toFile())
    } catch (e: Exception) {
        // Desktop.open throws IllegalArgumentException for a missing folder and UnsupportedOperationException without a desktop.
        onError("${file.parent} could not be opened: ${e.message}")
    }
}

private fun pickFile(field: FileField): Path? {
    val title = when (field) {
        FileField.CA -> "Choose the CA certificate"
        FileField.CERT -> "Choose the client certificate"
        FileField.KEY -> "Choose the private key"
        FileField.PFX -> "Choose the PKCS#12 / PFX bundle"
    }
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply { isVisible = true }
    val dir = dialog.directory ?: return null
    val file = dialog.file ?: return null
    return Path.of(dir, file)
}
