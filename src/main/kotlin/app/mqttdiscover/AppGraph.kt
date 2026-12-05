package app.mqttdiscover

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.CallbackRateRecorder
import app.mqttdiscover.diag.DiagnosticsReport
import app.mqttdiscover.diag.FrameStallRecorder
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.mqtt.HiveMqConnectionFactory
import app.mqttdiscover.mqtt.MqttConnectionFactory
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.ProfileStore
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/** Process-wide resources shared by the independent workspace lifetimes (D34). */
class AppGraph(
    val limits: RuntimeLimits = RuntimeLimits(),
    configFile: Path = ConfigLocation.profilesFile(),
    val reportPath: Path? = System.getProperty("mqttdiscover.report")?.let(Path::of),
    val autoConnect: Boolean = System.getProperty("mqttdiscover.autoconnect") != null,
    val loggingWarning: String? = null,
    private val connectionFactory: MqttConnectionFactory = HiveMqConnectionFactory(),
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val profileStore = ProfileStore(configFile)
    val tlsLoader = TlsMaterialLoader()
    val secrets = SessionSecrets()
    val latency = LatencyRecorder()
    val callbackRate = CallbackRateRecorder()
    val frames = FrameStallRecorder()
    private val workspaces = CopyOnWriteArrayList<WorkspaceRuntime>()

    @Volatile private var finalStatus: StatusCounters? = null
    val diagnostics = DiagnosticsReport(latency, frames, callbackRate, { finalStatus ?: workspaceStatus() })

    private fun workspaceStatus() = workspaces.firstOrNull()?.uiBridge?.revisions?.value?.status ?: StatusCounters.ZERO

    @Volatile var profileNames: Map<String, String> = emptyMap()

    init {
        reportPath?.let { diagnostics.start(appScope, it) }
    }

    fun createWorkspace(profileId: String): WorkspaceRuntime =
        WorkspaceRuntime(profileId, this, connectionFactory, workspaces::remove).also(workspaces::add)

    fun shutdown() {
        // The JVM shutdown hook may write again after the state-owner thread and its history have been released.
        if (finalStatus == null) finalStatus = workspaceStatus()
        try {
            reportPath?.let(diagnostics::write)
        } finally {
            runBlocking { workspaces.forEach { it.close() } }
            secrets.clearAll()
            appScope.cancel()
        }
    }
}
