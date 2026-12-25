package app.mqttdiscover.workspace

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.AppGraph
import app.mqttdiscover.compare.CompareJobs
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.export.JsonLinesExporter
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.MqttConnectionFactory
import app.mqttdiscover.mqtt.SubscriptionManager
import app.mqttdiscover.payload.PayloadFiles
import app.mqttdiscover.payload.PayloadJobs
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.PublishRecall
import app.mqttdiscover.publisher.PublishService
import app.mqttdiscover.publisher.PublisherController
import app.mqttdiscover.publisher.Publishing
import app.mqttdiscover.publisher.RetainedClearService
import app.mqttdiscover.publisher.text
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.UiBridge
import app.mqttdiscover.runtime.stateOwnerThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One investigation's connection, incoming records, editor state and asynchronous work (D34). */
class WorkspaceRuntime internal constructor(
    profileId: String,
    app: AppGraph,
    factory: MqttConnectionFactory,
    private val onClosed: (WorkspaceRuntime) -> Unit,
) {
    val id = WorkspaceId.fresh()
    internal val graph = app
    var profileId by mutableStateOf(profileId)
        private set
    val scope = CoroutineScope(app.appScope.coroutineContext + SupervisorJob(app.appScope.coroutineContext.job))
    val connections = ConnectionManager(
        factory,
        app.tlsLoader,
        app.secrets,
        scope,
        identity = WorkspaceIdentityGate(app.identities, id) { owner ->
            app.workspaces.get(owner)?.let {
                app.settings.profileName(it.profileId) ?: it.profileId
            }
        },
    )
    val subscriptions = SubscriptionManager(connections, scope)
    private val ingress = IngressQueue(app.limits, app.resourceBudget, id)
    private val stateThread = stateOwnerThread("state-owner-${id.value}")
    val stateOwner = StateOwner(app.limits, ingress, stateThread, app.latency, app.resourceBudget, app.pressure)
    val uiBridge = UiBridge(stateOwner, app.limits, app.latency, memory = { app.memory.latest })
    val view = WorkspaceView(stateOwner, uiBridge)
    val payloadJobs = PayloadJobs(stateOwner, app.limits, parent = scope.coroutineContext.job, budget = app.resourceBudget)
    val compareJobs = CompareJobs(stateOwner, app.limits, parent = scope.coroutineContext.job, budget = app.resourceBudget)
    val exporter = JsonLinesExporter(stateOwner, scope)
    val publishService = PublishService(connections, scope, profileName = { app.settings.profileName(it) })
    val recall = PublishRecall(app.recallPool, id)
    val publisher =
        PublisherController(
            DraftFactory(app.limits),
            publishService,
            stateOwner,
            scope,
            app.limits,
            recall = recall,
            budget = app.resourceBudget,
        )
    val retainedClear = RetainedClearService(connections, scope, DraftFactory(app.limits), { app.settings.profileName(it) })
    val payloadFiles = PayloadFiles(app.resourceBudget)
    val limits = app.limits
    val publishing = Publishing(
        controller = publisher,
        recall = recall,
        recallPool = app.recallPool,
        files = payloadFiles,
        savedStore = app.savedMessages,
        scope = scope,
        maxPayloadBytes = app.limits.maxPayloadBytes,
        localIntent = ::localIntent,
        isCurrent = ::isCurrent,
        chooser = app.payloadFileChooser,
        profile = { profileId to (app.settings.profileName(profileId) ?: profileId) },
    )
    val ui = WorkspaceUiState(this)

    private val closeLock = Mutex()
    private var revision = 0L
    private var invalidThrough = 0L

    @Volatile private var closing = false
    private var profileInitialized = false
    private var pendingSubscriptions: List<SubscriptionSpec>? = null

    init {
        stateOwner.start(scope)
        uiBridge.start(scope)
        connections.addMessageSink {
            app.callbackRate.onDelivery()
            ingress.offer(it)
        }
        // A recalled entry keeps the last outcome its operation reported; operations themselves are a short list.
        scope.launch { publishService.operations.collect { ops -> ops.forEach { recall.updateOutcome(it.id, it.text()) } } }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connections.workspaceResets.collect {
                invalidateIntents()
                stateOwner.resetFor(it)
                publisher.resetWorkspace()
                ui.selection.clear()
            }
        }
    }

    /** During single-workspace operation the profile selector reuses the visible workspace. */
    @Synchronized
    internal fun associateProfile(id: String) {
        if (profileId != id) {
            invalidateIntents()
            profileId = id
        }
    }

    /** Loads the profile's subscriptions, and connects for load runs, once per workspace lifetime. */
    @Synchronized
    fun initializeProfile(profile: EnvironmentProfile, connect: Boolean = false) {
        if (profileInitialized || profile.id != profileId || closing) return
        profileInitialized = true
        subscriptions.load(profile.subscriptions)
        if (connect) connect(profile)
    }

    /**
     * The only way to connect this workspace: subscriptions saved while it was connected apply now, then it connects.
     * Automatic reconnects keep the subscriptions of the session (D27).
     */
    @Synchronized
    fun connect(profile: EnvironmentProfile) {
        pendingSubscriptions?.takeIf { profile.id == profileId }?.let(subscriptions::load)
        pendingSubscriptions = null
        connections.connect(profile)
    }

    /**
     * After profiles were saved: [before] and [after] are this workspace's profile, [after] null when it was deleted.
     * Saved subscriptions apply at once when [idle], otherwise at the next [connect].
     */
    @Synchronized
    fun profileSaved(before: EnvironmentProfile?, after: EnvironmentProfile?, idle: Boolean) {
        when {
            after == null -> pendingSubscriptions = null

            idle -> {
                pendingSubscriptions = null
                subscriptions.load(after.subscriptions)
            }

            before?.subscriptions != after.subscriptions -> pendingSubscriptions = after.subscriptions
        }
    }

    @Synchronized
    fun localIntent(): WorkspaceIntent {
        check(!closing)
        return WorkspaceIntent(id, connections.generation.value, null, ++revision)
    }

    @Synchronized
    fun transportIntent(): WorkspaceIntent? {
        if (closing) return null
        val attempt = connections.attemptId ?: return null
        return WorkspaceIntent(id, connections.generation.value, attempt, ++revision)
    }

    @Synchronized
    fun isCurrent(intent: WorkspaceIntent): Boolean {
        if (closing || intent.workspaceId != id || intent.generation != connections.generation.value) return false
        return intent.revision > invalidThrough && (intent.attemptId == null || intent.attemptId == connections.attemptId)
    }

    @Synchronized
    private fun invalidateIntents() {
        invalidThrough = ++revision
    }

    fun clearWorkspace() {
        invalidateIntents()
        stateOwner.clearWorkspace()
        ui.selection.clear()
        uiBridge.refresh()
    }

    suspend fun close() = withContext(NonCancellable) {
        closeLock.withLock {
            if (closing) return@withLock
            closing = true
            try {
                connections.close()
                scope.coroutineContext.job.cancelAndJoin()
                payloadJobs.releaseAfterClose()
                compareJobs.releaseAfterClose()
                publisher.releaseAfterClose()
                stateOwner.releaseAfterClose()
                uiBridge.tickNow()
            } finally {
                recall.clear()
                stateThread.close()
                onClosed(this@WorkspaceRuntime)
            }
        }
    }
}
