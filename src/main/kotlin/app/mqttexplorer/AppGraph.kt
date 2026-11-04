package app.mqttexplorer

import app.mqttexplorer.core.RuntimeLimits
import app.mqttexplorer.diag.CallbackRateRecorder
import app.mqttexplorer.diag.DiagnosticsReport
import app.mqttexplorer.diag.FrameStallRecorder
import app.mqttexplorer.diag.LatencyRecorder
import app.mqttexplorer.payload.PayloadJobs
import app.mqttexplorer.publisher.DraftFactory
import app.mqttexplorer.publisher.PublishService
import app.mqttexplorer.ui.publish.PublisherController
import app.mqttexplorer.runtime.IngressQueue
import app.mqttexplorer.runtime.StateOwner
import app.mqttexplorer.runtime.UiBridge
import app.mqttexplorer.mqtt.ConnectionManager
import app.mqttexplorer.mqtt.HiveMqConnectionFactory
import app.mqttexplorer.mqtt.SessionSecrets
import app.mqttexplorer.mqtt.SubscriptionManager
import app.mqttexplorer.profiles.ConfigLocation
import app.mqttexplorer.profiles.ProfileStore
import app.mqttexplorer.tls.TlsMaterialLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path

/** Composition root. Slices 2 and 3 add their components here. */
class AppGraph(
    val limits: RuntimeLimits = RuntimeLimits(),
    configFile: Path = ConfigLocation.profilesFile(),
    /** Diagnostics report target (`-Dmqttexplorer.report`); null disables the report and the frame loop. */
    val reportPath: Path? = System.getProperty("mqttexplorer.report")?.let(Path::of),
    /** Load-test hook (`-Dmqttexplorer.autoconnect`): connect the last active profile on start. */
    val autoConnect: Boolean = System.getProperty("mqttexplorer.autoconnect") != null,
    /** Shown in the status strip when the log directory isn't writable. */
    val loggingWarning: String? = null,
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val profileStore = ProfileStore(configFile)
    val tlsLoader = TlsMaterialLoader()
    val secrets = SessionSecrets()
    val connections = ConnectionManager(HiveMqConnectionFactory(), tlsLoader, secrets, appScope)
    val subscriptions = SubscriptionManager(connections, appScope)
    val latency = LatencyRecorder()
    val ingress = IngressQueue(limits)
    private val stateThread = newSingleThreadContext("state-owner")
    val stateOwner = StateOwner(limits, ingress, stateThread, latency)
    val uiBridge = UiBridge(stateOwner, limits, latency)
    val payloadJobs = PayloadJobs(stateOwner, limits)
    val callbackRate = CallbackRateRecorder()
    val frames = FrameStallRecorder()
    val diagnostics = DiagnosticsReport(latency, frames, callbackRate, { uiBridge.revisions.value.status })

    /** Profile id → name, kept current by the UI so publish outcomes can name the environment. */
    @Volatile var profileNames: Map<String, String> = emptyMap()
    val publishService = PublishService(connections, appScope, profileName = { profileNames[it] })
    val publisher = PublisherController(DraftFactory(limits), publishService, stateOwner, appScope, limits)

    init {
        stateOwner.start(appScope)
        uiBridge.start(appScope)
        connections.addMessageSink {
            callbackRate.onDelivery()
            ingress.offer(it)
        }
        reportPath?.let { diagnostics.start(appScope, it) }
        appScope.launch {
            connections.workspaceResets.collect {
                stateOwner.resetFor(it)
                publisher.resetWorkspace()
            }
        }
    }

    fun shutdown() {
        runBlocking { withTimeoutOrNull(2_000) { connections.activeConnection?.disconnect() } }
        secrets.clearAll()
        appScope.cancel()
        stateThread.close()
        reportPath?.let(diagnostics::write)
    }
}
