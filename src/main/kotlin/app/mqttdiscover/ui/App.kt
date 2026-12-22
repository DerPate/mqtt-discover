package app.mqttdiscover.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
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
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.ui.about.AboutDialogContent
import app.mqttdiscover.ui.about.AboutInfo
import app.mqttdiscover.ui.about.LicenseEntry
import app.mqttdiscover.ui.about.LicensesContent
import app.mqttdiscover.ui.about.ThirdPartyLicenses
import app.mqttdiscover.ui.connection.ConnectionBar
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
import app.mqttdiscover.ui.publish.LibraryMode
import app.mqttdiscover.ui.publish.LibraryRow
import app.mqttdiscover.ui.publish.MessageLibraryContent
import app.mqttdiscover.ui.publish.NamePromptContent
import app.mqttdiscover.ui.publish.PublishActions
import app.mqttdiscover.ui.publish.PublishPane
import app.mqttdiscover.ui.publish.PublishUiState
import app.mqttdiscover.ui.publish.loadDraft
import app.mqttdiscover.ui.status.BatchSegment
import app.mqttdiscover.ui.status.LinkNotice
import app.mqttdiscover.ui.status.StatusStrip
import app.mqttdiscover.ui.subscriptions.SubscriptionStrip
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.LocalTourController
import app.mqttdiscover.ui.tour.TourController
import app.mqttdiscover.ui.tour.TourOrigin
import app.mqttdiscover.ui.tree.ClearRetainedDialogContent
import app.mqttdiscover.ui.tree.TreeActions
import app.mqttdiscover.ui.tree.TreeColumnsControl
import app.mqttdiscover.ui.tree.TreeColumnsState
import app.mqttdiscover.ui.tree.TreeExportEntry
import app.mqttdiscover.ui.tree.TreeMenu
import app.mqttdiscover.ui.tree.TreePane
import app.mqttdiscover.update.DOWNLOADS_PAGE_URI
import app.mqttdiscover.workspace.WorkspaceRuntime
import app.mqttdiscover.workspace.WorkspaceUiState
import kotlinx.coroutines.CoroutineScope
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
    val writable: Boolean get() = loadResult is ProfileLoadResult.Loaded || loadResult == ProfileLoadResult.NotFound

    /** Begins an empty document after a broken file was moved away; the theme picked meanwhile stays (D48). */
    fun startOver() {
        loadResult = ProfileLoadResult.NotFound
        doc = ProfilesDocument(profiles = emptyList(), lastActiveProfileId = null, theme = doc.theme)
    }
}

/** The tour's sample workspace stores nothing (D45): its columns last for the tour and it offers no Keep. */
private fun treeColumnsControl(
    profileId: String,
    state: TreeColumnsState,
    document: AppDocument,
    names: Map<String, String>,
): TreeColumnsControl {
    if (profileId == TourSample.PROFILE_ID) {
        return TreeColumnsControl(state.layout, { state.change(it) {} }, false, {}, TourSample.profile.name, canKeep = false)
    }
    state.seed(document.savedTreeLayout(profileId))
    val store: (TreeLayout?) -> Unit = { document.keepTreeLayout(profileId, it) }
    return TreeColumnsControl(
        layout = state.layout,
        onLayoutChange = { state.change(it, store) },
        keep = state.keep,
        onKeepChange = { state.setKeep(it, store) },
        profileName = names[profileId] ?: profileId,
    )
}

/** The tree layout kept for [profileId] (D47), or null when its workspaces start fresh. */
fun AppDocument.savedTreeLayout(profileId: String): TreeLayout? = doc.treeLayouts?.get(profileId)

/** Keeps [layout] for [profileId], or forgets it when null; written with the window size when the app closes. */
fun AppDocument.keepTreeLayout(profileId: String, layout: TreeLayout?) {
    val next = (doc.treeLayouts.orEmpty() - profileId).let { if (layout == null) it else it + (profileId to layout) }
    doc = doc.copy(treeLayouts = next.takeIf { it.isNotEmpty() })
}

@Composable
fun App(
    graph: AppGraph,
    workspace: WorkspaceRuntime,
    document: AppDocument,
    treeFraction: Float,
    onTreeFractionChange: (Float) -> Unit,
    /** Choosing a profile opens or focuses that profile's workspace (design §3.4, mockup). */
    onOpenProfile: (EnvironmentProfile) -> Unit,
) {
    val state by workspace.connections.state.collectAsState()
    val subs by workspace.subscriptions.subscriptions.collectAsState()
    val revision by workspace.uiBridge.revisions.collectAsState()
    val ui = workspace.ui
    val selection = ui.selection
    val nowNanos by produceState(System.nanoTime()) {
        while (true) {
            delay(100)
            value = System.nanoTime()
        }
    }
    var flushed by remember { mutableStateOf(false) }
    LaunchedEffect(revision.revision) {
        withFrameNanos { }
        workspace.uiBridge.reportDisplayed(revision.revision, System.nanoTime())
        flushed = true
        withFrameNanos { }
        flushed = false
    }
    if (graph.reportPath != null) {
        LaunchedEffect(Unit) { while (true) withFrameNanos { graph.frames.onFrame() } }
    }
    val payloadView by workspace.payloadJobs.view.collectAsState()
    val payloadSearch by workspace.payloadJobs.search.collectAsState()
    val compareView by workspace.compareJobs.view.collectAsState()
    val inspected = revision.selection
    val uiScope = rememberCoroutineScope()
    val treeActions = remember(workspace) { TreeActions(workspace.stateOwner, workspace.retainedClear, uiScope) { ui.notice = it } }
    val clearBatch by workspace.retainedClear.batch.collectAsState()
    val exports = ui.exports
    val exportState by exports.state.collectAsState()
    val updateNotice by graph.releaseUpdates.notice.collectAsState()
    var browserFailed by remember { mutableStateOf(false) }
    val openDownloads = { openDownloadsPage(graph.appScope) { browserFailed = true } }
    // Unknown while the menu's scope is still being computed; both entries stay disabled until it is known.
    val hasTopics = (treeActions.menuTopics ?: 0) > 0
    LaunchedEffect(inspected?.path) {
        ui.onInspectionPath(inspected?.path)
        workspace.payloadJobs.find(ui.query)
    }
    LaunchedEffect(inspected?.path, inspected?.selectionRevision, ui.viewMode) {
        workspace.payloadJobs.show(inspected?.shown, ui.viewMode, inspected?.selectionRevision ?: 0)
    }
    LaunchedEffect(inspected?.path, ui.viewMode) { if (ui.viewMode != ViewMode.CHANGES) workspace.compareJobs.stop() }
    LaunchedEffect(inspected?.path, inspected?.compareRevision, ui.viewMode) {
        if (ui.viewMode != ViewMode.CHANGES) return@LaunchedEffect
        val s = inspected
        val against = if (s?.base != null) CompareAgainst.BASE else CompareAgainst.PREVIOUS
        workspace.compareJobs.show(s?.shown, s?.compareWith, against, s?.compareRevision ?: 0)
    }
    val inspectActions = remember(workspace) {
        object : InspectActions {
            override fun copyTopic() {
                val path = workspace.uiBridge.revisions.value.selection?.path ?: return
                Clipboard.setText(path)
                ui.notice = "Topic copied."
            }
            override fun copyToPublisher(r: MessageRecord) {
                workspace.publisher.copyFrom(r, editBinary = true)
                ui.rightTab = RightTab.PUBLISH
            }
            override fun prepareRetainedClear(topic: String) {
                workspace.publisher.prepareRetainedClear(topic)
                ui.rightTab = RightTab.PUBLISH
            }
            override fun pin(id: Long) {
                workspace.stateOwner.pin(id)
                workspace.uiBridge.refresh()
            }
            override fun followLatest() {
                workspace.stateOwner.followLatest()
                workspace.uiBridge.refresh()
            }
            override fun setMode(m: ViewMode) {
                ui.viewMode = m
            }
            override fun find(q: String) {
                ui.query = q
                workspace.payloadJobs.find(q)
            }
            override fun wrap(wrap: RowWrap) = workspace.payloadJobs.wrap(wrap)
            override fun setBase(id: Long) {
                workspace.stateOwner.setBase(id)
                workspace.uiBridge.refresh()
            }
            override fun clearBase() {
                workspace.stateOwner.clearBase()
                workspace.uiBridge.refresh()
            }
            override fun export() {
                val path = workspace.uiBridge.revisions.value.selection?.path ?: return
                exports.open(ExportScope.Topic(path))
            }
            override fun copyDiff() {
                val v = workspace.compareJobs.view.value as? CompareView.Ready ?: return
                uiScope.launch {
                    withContext(Dispatchers.IO) { Clipboard.setText(DiffText.render(v, java.time.ZoneId.systemDefault())) }
                    ui.notice = "Diff copied."
                }
            }
            override fun saveOriginal(r: MessageRecord) = ui.payloadFiles.saveOriginal(r)

            override fun copyAll() {
                val payload = workspace.uiBridge.revisions.value.selection?.shown?.payload ?: return
                uiScope.launch {
                    withContext(Dispatchers.IO) { Clipboard.setText(payload.copyBytes().decodeToString()) }
                    ui.notice = "Copied ${payload.size.grouped()} bytes from the original payload."
                }
            }
        }
    }
    var editingProfiles by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var aboutNote by remember { mutableStateOf<String?>(null) }
    var licensesOpen by remember { mutableStateOf(false) }
    val doc = document.doc
    val active = doc.profiles.firstOrNull { it.id == workspace.profileId }
        ?: TourSample.profile.takeIf { workspace.profileId == TourSample.PROFILE_ID }

    val session = ui.session
    LaunchedEffect(active?.id) {
        session.onActiveProfileChanged(active?.id)
        // Once per workspace: coming back to its tab must not reload subscriptions or connect again.
        // The tour's sample workspace connects at once: its broker is in-process (D45).
        active?.let { workspace.initializeProfile(it, connect = graph.autoConnect || it.id == TourSample.PROFILE_ID) }
    }
    LaunchedEffect(doc.profiles) { graph.profileNames = doc.profiles.associate { it.id to it.name } }
    val publishTarget = publishTarget(active, state)
    val tour = LocalTourController.current
    TourTabs(tour, ui)
    LaunchedEffect(publishTarget) { workspace.publisher.setTarget(publishTarget) }

    LaunchedEffect(ui.notice) {
        if (ui.notice != null) {
            delay(NOTICE_DURATION)
            ui.notice = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        (document.loadResult as? ProfileLoadResult.Unsupported)?.let { Text(it.message, color = Tokens.err) }
        (document.loadResult as? ProfileLoadResult.Malformed)?.let { bad ->
            ConfigErrorBanner(bad.message) {
                try {
                    graph.profileStore.quarantineBrokenFile()
                    workspace.associateProfile("")
                    document.startOver()
                } catch (e: IOException) {
                    ui.notice = "The file could not be moved: ${e.message}"
                }
            }
        }
        AppWindowContent(
            topBar = {
                ConnectionBar(
                    profiles = doc.profiles,
                    active = active,
                    state = state,
                    onSelectProfile = onOpenProfile,
                    onConnect = {
                        active?.let {
                            session.beforeExplicitConnect(it)
                            workspace.connections.connect(it)
                        }
                    },
                    onDisconnect = workspace.connections::disconnect,
                    onEditProfiles = { editingProfiles = document.loadResult !is ProfileLoadResult.Unsupported },
                    onAbout = { aboutOpen = true },
                    onPickTheme = { document.chooseTheme(it, graph.profileStore) },
                )
            },
            subscriptions = { SubscriptionStrip(subs, workspace.subscriptions::add, workspace.subscriptions::remove) },
            left = {
                TreePane(
                    revision = revision,
                    selectedPath = selection.anchor,
                    onFold = { ui.treeFolded = true },
                    listState = ui.treeListState,
                    columns = treeColumnsControl(workspace.profileId, ui.treeColumns, document, graph.profileNames),
                    columnsMenuOpen = LocalTourController.current?.step?.columnsMenu == true,
                    onQueryChange = {
                        workspace.stateOwner.setTopicQuery(it)
                        workspace.uiBridge.refresh()
                    },
                    nowNanos = nowNanos,
                    onToggle = { path, expand ->
                        workspace.stateOwner.setExpanded(path, expand)
                        workspace.uiBridge.refresh()
                    },
                    onSelect = {
                        workspace.stateOwner.select(it)
                        workspace.uiBridge.refresh()
                    },
                    onCollapseAll = {
                        workspace.stateOwner.collapseAll()
                        workspace.uiBridge.refresh()
                    },
                    onClear = {
                        workspace.clearWorkspace()
                        ui.notice = "Workspace cleared. Counters and history start from zero."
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
                    tab = ui.rightTab,
                    onTab = { ui.rightTab = it },
                    inspect = {
                        InspectPane(
                            selection = inspected,
                            view = payloadView,
                            search = payloadSearch,
                            version = (state as? ConnectionState.Connected)?.version ?: active?.version ?: MqttVersion.V5,
                            connected = state is ConnectionState.Connected,
                            actions = inspectActions,
                            compare = compareView,
                            mode = ui.viewMode,
                            query = ui.query,
                            historyFolded = ui.historyFolded,
                            onHistoryFold = { ui.historyFolded = it },
                            metadataOpen = ui.metadataOpen,
                            onMetadataOpen = { ui.metadataOpen = it },
                            foldState = ui.jsonFolds,
                        )
                    },
                    publish = {
                        val p = workspace.publisher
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
                                decodedBytes = p.decodedBytes.collectAsState().value,
                                conversionError = p.conversionError.collectAsState().value,
                                pendingFile = ui.payloadFiles.pendingReplace.collectAsState().value,
                            ),
                            remember(workspace) {
                                object : PublishActions by p {
                                    override fun loadPayloadFile() = ui.payloadFiles.load()
                                    override fun confirmPayloadFile() = ui.payloadFiles.confirmReplace()
                                    override fun cancelPayloadFile() = ui.payloadFiles.cancelReplace()
                                    override fun openLibrary(mode: LibraryMode) {
                                        if (mode == LibraryMode.SAVED) ui.savedMessages.refresh()
                                        ui.library = mode
                                    }
                                    override fun saveDraftAs() = ui.savedMessages.openSave()
                                }
                            },
                            onOriginalWrap = p.originalRows::wrap,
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
                    export = if (exportState !is ExportUiState.Running && exportState !is ExportUiState.Finished) {
                        null
                    } else {
                        {
                            ExportStatusLine(
                                exportState,
                                onCancel = exports::cancel,
                                onShowFolder = {
                                    (exportState as? ExportUiState.Finished)?.file?.let { showInFolder(it) { ui.notice = it } }
                                },
                                onDismiss = exports::dismiss,
                            )
                        }
                    },
                    batch = clearBatch?.let { b ->
                        val retry = (b as? ClearBatch.Finished)?.takeIf {
                            (state as? ConnectionState.Connected)?.profileId == it.target.profileId
                        }
                        BatchSegment(
                            b,
                            workspace.retainedClear::stop,
                            retry?.let { f ->
                                { treeActions.retry(f) }
                            },
                            workspace.retainedClear::dismiss,
                        )
                    },
                    updateNotice = updateNotice,
                    onOpenUpdate = openDownloads,
                )
                ui.notice?.let {
                    Text(
                        it,
                        color = Tokens.text,
                        fontSize = Tokens.hintSize,
                        fontFamily = Tokens.uiFont,
                        modifier = Modifier.align(Alignment.CenterEnd).background(Tokens.panel).padding(horizontal = 12.dp),
                    )
                }
                if (browserFailed) {
                    // Stays until dismissed, so the link can be selected and copied (D42).
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().background(Tokens.panel).padding(horizontal = 12.dp)) {
                        Box(Modifier.align(Alignment.Center)) {
                            LinkNotice(
                                "The downloads page could not be opened. Open it in your browser:",
                                DOWNLOADS_PAGE_URI.toString(),
                                onOpen = openDownloads,
                                onDismiss = { browserFailed = false },
                            )
                        }
                    }
                }
            },
            initialTreeFraction = treeFraction,
            onTreeFractionChange = onTreeFractionChange,
            treeFolded = ui.treeFolded,
            onUnfoldTree = { ui.treeFolded = false },
        )
    }

    if (ui.library == LibraryMode.RECENT) {
        val entries = graph.recallPool.all.collectAsState().value.filter { it.workspaceId == workspace.id }
        DialogWindow(onCloseRequest = {
            ui.library = null
        }, title = "Recent sends", state = rememberDialogState(size = dialogSize(DpSize(640.dp, 520.dp)))) {
            MessageLibraryContent(
                title = "Recent sends · ${active?.name.orEmpty()}",
                empty = "Messages accepted by Send appear here during this workspace session.",
                rows = entries.map { e ->
                    val content = if (e.draft != null) "QoS ${e.qos.code}" else "Content exceeds recall limit"
                    LibraryRow(
                        e.id.toString(),
                        e.topic,
                        "${e.outcome} · ${PreviewText.sizeLabel(e.bytes.toLong())} · $content",
                        e.draft != null,
                    )
                },
                dirty = workspace.publisher.isDirty,
                onLoad = { id ->
                    val draft = workspace.recall.get(id.toLong())?.draft
                    if (draft != null &&
                        workspace.publisher.loadDraft(draft, workspace.publisher.payloadTicket)
                    ) {
                        ui.rightTab = RightTab.PUBLISH
                    }
                    ui.library = null
                },
                onClose = { ui.library = null },
            )
        }
    }

    if (ui.library == LibraryMode.SAVED) {
        val saved = ui.savedMessages
        DialogWindow(onCloseRequest = {
            ui.library = null
        }, title = "Saved messages", state = rememberDialogState(size = dialogSize(DpSize(640.dp, 520.dp)))) {
            MessageLibraryContent(
                title = "Saved messages · ${active?.name.orEmpty()}",
                empty = "Use “Save draft as…” to keep a named message for this profile.",
                rows = saved.messages.collectAsState().value,
                dirty = workspace.publisher.isDirty,
                onLoad = { id ->
                    saved.load(id)
                    ui.library = null
                    ui.rightTab = RightTab.PUBLISH
                },
                onClose = { ui.library = null },
                onRename = { id -> saved.openRename(id, saved.messages.value.firstOrNull { it.id == id }?.title.orEmpty()) },
                onDelete = saved::delete,
            )
        }
    }

    ui.savedMessages.prompt.collectAsState().value?.let { prompt ->
        DialogWindow(
            onCloseRequest = ui.savedMessages::cancel,
            title = prompt.title,
            state = rememberDialogState(size = dialogSize(DpSize(420.dp, 200.dp))),
        ) {
            NamePromptContent(prompt, onSubmit = ui.savedMessages::submit, onCancel = ui.savedMessages::cancel)
        }
    }

    (exportState as? ExportUiState.Dialog)?.let { d ->
        val source = active?.let(ExportSource::of)
        DialogWindow(
            onCloseRequest = exports::dismiss,
            title = "Export history",
            state = rememberDialogState(size = dialogSize(DpSize(580.dp, 460.dp))),
        ) {
            ExportDialogContent(
                d,
                source,
                fileName = { mode -> exports.fileName(mode, source).orEmpty() },
                onSave = { mode -> exports.start(mode, source, workspace.uiBridge.revisions.value.status) },
                onCancel = exports::dismiss,
            )
        }
    }

    if (editingProfiles) {
        ProfilesDialogWindow(graph, document, active?.id, onClose = { editingProfiles = false }, onNotice = { ui.notice = it })
    }

    if (aboutOpen) {
        DialogWindow(
            onCloseRequest = {
                aboutOpen = false
                aboutNote = null
            },
            title = "About MQTT Discover",
            state = rememberDialogState(size = dialogSize(DpSize(580.dp, 720.dp))),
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
                onTakeTour = tour?.let { t ->
                    {
                        aboutOpen = false
                        aboutNote = null
                        t.start(TourOrigin.ABOUT)
                    }
                },
            )
        }
    }

    treeActions.dialog?.let { d ->
        DialogWindow(
            onCloseRequest = treeActions::cancel,
            title = "Clear retained messages",
            state = rememberDialogState(size = dialogSize(DpSize(560.dp, 480.dp))),
        ) {
            // Reads `state`, so the dialog re-evaluates when the connection changes while it is open.
            val current = state is ConnectionState.Connected && workspace.retainedClear.isCurrent(d.target)
            ClearRetainedDialogContent(d.topics, d.belowSelected, d.target.profileName, current, treeActions::confirm, treeActions::cancel)
        }
    }

    if (licensesOpen) {
        DialogWindow(
            onCloseRequest = { licensesOpen = false },
            title = "Third-party licenses",
            state = rememberDialogState(size = dialogSize(DpSize(760.dp, 640.dp))),
        ) {
            val entries by produceState(emptyList<LicenseEntry>()) { value = withContext(Dispatchers.IO) { ThirdPartyLicenses.load() } }
            LicensesContent(entries, onClose = { licensesOpen = false })
        }
    }

    (state as? ConnectionState.SecretRequired)?.let { prompt ->
        val profile = doc.profiles.firstOrNull { it.id == prompt.profileId }
        DialogWindow(
            onCloseRequest = workspace.connections::cancelSecretPrompt,
            title = "Password",
            state = rememberDialogState(size = dialogSize(DpSize(440.dp, 240.dp))),
            resizable = false,
        ) {
            PasswordPromptContent(
                fileName = prompt.file?.fileName?.toString() ?: profile?.username.orEmpty(),
                profileName = profile?.name.orEmpty(),
                error = prompt.error,
                onSubmit = { workspace.connections.provideSecret(prompt.profileId, prompt.kind, it) },
                onCancel = workspace.connections::cancelSecretPrompt,
                emptyMessage = when (prompt.kind) {
                    SecretKind.BUNDLE_PASSWORD -> "Enter the bundle password."
                    SecretKind.KEY_PASSWORD -> "Enter the key password."
                    SecretKind.USERNAME_PASSWORD -> "Enter the password."
                },
            )
        }
    }
}

/** Native save dialog for an export (D33) or a raw payload; null when it is closed without a file. */
internal fun saveFile(suggested: String, title: String = "Save export"): Path? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE).apply {
        file = suggested
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val file = dialog.file ?: return null
    return Path.of(dir, file)
}

/** Native open dialog for "Load payload from file…"; null when it is closed without a file. */
internal fun openPayloadFile(): Path? = openFile("Load payload from file")

/** Native open dialog; null when it is closed without a file. */
internal fun openFile(title: String): Path? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply { isVisible = true }
    val dir = dialog.directory ?: return null
    val file = dialog.file ?: return null
    return Path.of(dir, file)
}

/** Opens the downloads page off the UI thread (D42); Desktop.browse can block while the browser starts. */
private fun openDownloadsPage(scope: CoroutineScope, onFailed: () -> Unit) {
    scope.launch(Dispatchers.IO) {
        try {
            Desktop.getDesktop().browse(DOWNLOADS_PAGE_URI)
        } catch (_: Exception) {
            // Desktop.browse throws IOException when no browser starts and UnsupportedOperationException without a desktop.
            withContext(Dispatchers.Main) { onFailed() }
        }
    }
}

private fun showInFolder(file: Path, onError: (String) -> Unit) {
    try {
        Desktop.getDesktop().open(file.toAbsolutePath().parent.toFile())
    } catch (e: Exception) {
        // Desktop.open throws IllegalArgumentException for a missing folder and UnsupportedOperationException without a desktop.
        onError("${file.parent} could not be opened: ${e.message}")
    }
}

internal fun pickFile(field: FileField): Path? {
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

/** The tour shows Inspect and Publish at their stops and leaves the right pane on the tab it found (D45). */
@Composable
private fun TourTabs(tour: TourController?, ui: WorkspaceUiState) {
    var before by remember { mutableStateOf<RightTab?>(null) }
    val step = tour?.step
    LaunchedEffect(step) {
        if (step != null) {
            if (before == null) before = ui.rightTab
            step.tab?.let { ui.rightTab = it }
        } else {
            before?.let { ui.rightTab = it }
            before = null
        }
    }
}
