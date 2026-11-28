package app.mqttdiscover

import app.mqttdiscover.compare.CompareJobs
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.CallbackRateRecorder
import app.mqttdiscover.diag.DiagnosticsReport
import app.mqttdiscover.diag.FrameStallRecorder
import app.mqttdiscover.diag.LatencyRecorder
import app.mqttdiscover.export.JsonLinesExporter
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.HiveMqConnectionFactory
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.mqtt.SubscriptionManager
import app.mqttdiscover.payload.PayloadJobs
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.ProfileStore
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.PublishService
import app.mqttdiscover.publisher.RetainedClearService
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.UiBridge
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.ui.publish.PublisherController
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
    /** Diagnostics report target (`-Dmqttdiscover.report`); null disables the report and the frame loop. */
    val reportPath: Path? = System.getProperty("mqttdiscover.report")?.let(Path::of),
    /** Load-test hook (`-Dmqttdiscover.autoconnect`): connect the last active profile on start. */
    val autoConnect: Boolean = System.getProperty("mqttdiscover.autoconnect") != null,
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
    val compareJobs = CompareJobs(stateOwner, limits)
    val exporter = JsonLinesExporter(stateOwner, appScope)
    val callbackRate = CallbackRateRecorder()
    val frames = FrameStallRecorder()
    val diagnostics = DiagnosticsReport(latency, frames, callbackRate, { uiBridge.revisions.value.status })

    /** Profile id → name, kept current by the UI so publish outcomes can name the environment. */
    @Volatile var profileNames: Map<String, String> = emptyMap()
    val publishService = PublishService(connections, appScope, profileName = { profileNames[it] })
    val publisher = PublisherController(DraftFactory(limits), publishService, stateOwner, appScope, limits)
    val retainedClear = RetainedClearService(connections, appScope, DraftFactory(limits), { profileNames[it] })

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
