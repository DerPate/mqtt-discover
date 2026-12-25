package app.mqttdiscover

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.BuildInfo
import app.mqttdiscover.diag.CallbackRateRecorder
import app.mqttdiscover.diag.DiagnosticsReport
import app.mqttdiscover.diag.FrameStallRecorder
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.diag.ProcessMemorySampler
import app.mqttdiscover.mqtt.HiveMqConnectionFactory
import app.mqttdiscover.mqtt.MqttConnectionFactory
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.SavedSettings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.publisher.PayloadFileChooser
import app.mqttdiscover.publisher.RecallPool
import app.mqttdiscover.publisher.SavedMessageStore
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.tour.SampleBroker
import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.update.ReleaseUpdateService
import app.mqttdiscover.update.httpManifestFetch
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ClientIdentityReservations
import app.mqttdiscover.workspace.WorkspacePressureCoordinator
import app.mqttdiscover.workspace.WorkspaceRegistry
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import java.time.Clock
import java.util.concurrent.CopyOnWriteArrayList

/** Process-wide resources shared by the independent workspace lifetimes (D34). */
class AppGraph(
    val limits: RuntimeLimits = RuntimeLimits(),
    configFile: Path = ConfigLocation.profilesFile(),
    val reportPath: Path? = System.getProperty("mqttdiscover.report")?.let(Path::of),
    val autoConnect: Boolean = System.getProperty("mqttdiscover.autoconnect") != null,
    /** Load runs only: rotate the selected workspace every N seconds, so switching happens without input automation. */
    val cycleTabsSeconds: Long? = System.getProperty("mqttdiscover.cycleTabs")?.toLongOrNull(),
    val loggingWarning: String? = null,
    private val connectionFactory: MqttConnectionFactory = HiveMqConnectionFactory(),
    /** Serves the tour's sample workspace only (D45). */
    private val sampleFactory: MqttConnectionFactory = SampleBroker(),
    val memory: ProcessMemorySampler = ProcessMemorySampler(),
    /** The native file dialogs in the app; tests and load runs never open one. */
    val payloadFileChooser: PayloadFileChooser = PayloadFileChooser.NONE,
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val secrets = SessionSecrets()
    private val settingsStore = SettingsStore(configFile, secrets::retainProfiles)

    /** The saved settings (GLOSSARY.md), read once here; the only writer of their file. */
    val settings = SavedSettings(settingsStore)
    val savedMessages = SavedMessageStore(ConfigLocation.savedMessagesFile(configFile))

    /** One release check for the whole process, shared by all workspaces (D42); nothing is fetched until started. */
    val releaseUpdates = ReleaseUpdateService(
        BuildInfo.version,
        ConfigLocation.updateCheckFile(configFile),
        Clock.systemUTC(),
        fetchManifest = httpManifestFetch(),
    )
    val tlsLoader = TlsMaterialLoader()
    val latency = LatencyRecorder()
    val callbackRate = CallbackRateRecorder()
    val frames = FrameStallRecorder()
    val resourceBudget = AppResourceBudget(limits)
    internal val pressure = WorkspacePressureCoordinator()
    val recallPool = RecallPool(resourceBudget)
    val identities = ClientIdentityReservations()
    private val runtimes = CopyOnWriteArrayList<WorkspaceRuntime>()
    val workspaces = WorkspaceRegistry(::createWorkspace)

    @Volatile private var finalStatus: StatusCounters? = null
    val diagnostics =
        DiagnosticsReport(latency, frames, callbackRate, { finalStatus ?: workspaceStatus() }, { memory.latest }, workspaces = {
            runtimes.associate { it.profileId to it.uiBridge.revisions.value.status }
        })

    private fun workspaceStatus() = runtimes.firstOrNull { it.id == workspaces.state.value.selected }?.uiBridge?.revisions?.value?.status
        ?: runtimes.firstOrNull()?.uiBridge?.revisions?.value?.status ?: StatusCounters.ZERO

    init {
        memory.start(appScope)
        reportPath?.let { diagnostics.start(appScope, it) }
    }

    /** Called once by the real app at startup; returns at once, the request runs on `Dispatchers.IO`. */
    fun startReleaseUpdateCheck() {
        releaseUpdates.checkAtStartup(appScope)
    }

    fun createWorkspace(profileId: String): WorkspaceRuntime = WorkspaceRuntime(
        profileId,
        this,
        if (profileId == TourSample.PROFILE_ID) sampleFactory else connectionFactory,
        runtimes::remove,
    ).also(runtimes::add)

    fun shutdown() {
        // The JVM shutdown hook may write again after the state-owner thread and its history have been released.
        if (finalStatus == null) finalStatus = workspaceStatus()
        try {
            reportPath?.let(diagnostics::write)
        } finally {
            runBlocking { runtimes.forEach { it.close() } }
            secrets.clearAll()
            appScope.cancel()
        }
    }
}
