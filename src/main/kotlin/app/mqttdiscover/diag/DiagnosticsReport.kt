package app.mqttdiscover.diag

import app.mqttdiscover.runtime.StatusCounters
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jboss.logging.Logger
import oshi.SystemInfo
import java.io.IOException
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

data class EnvironmentInfo(
    val osName: String,
    val osVersion: String,
    val osArch: String,
    val availableProcessors: Int,
    val cpuModel: String,
    val totalMemoryBytes: Long,
    val javaVersion: String,
    val javaVendor: String,
    val jvmArgs: List<String>,
    val maxHeapBytes: Long,
    val appVersion: String?,
    val hivemqClientVersion: String?,
)

data class ReportCounters(
    val received: Long,
    val processed: Long,
    val ingressLoss: Long,
    val payloadsRejected: Long,
    val latestPayloadsDropped: Long,
    val historyEvicted: Long,
    val untrackedDeliveries: Long,
    val historyCount: Long,
    val historyBytes: Long,
    val queuedCount: Long,
    val queuedBytes: Long,
    val displayLagMs: Long,
)

/** One workspace's own counters in a multi-workspace run; [ReportDocument.counters] stays the selected workspace. */
data class WorkspaceCounters(
    val profileId: String,
    val processed: Long,
    val ingressLoss: Long,
    val payloadsRejected: Long,
    val untrackedDeliveries: Long,
    val historyCount: Long,
    val queuedCount: Long,
    val displayLagMs: Long,
)

data class MemorySample(val at: String, val residentBytes: Long)

data class MemoryReport(val peakResidentBytes: Long?, val currentResidentBytes: Long?, val samples: List<MemorySample>)

/** No topics, payloads or properties: only environment, timings, counters and memory (§16). */
data class ReportDocument(
    val writtenAt: String,
    val environment: EnvironmentInfo,
    val latency: Map<String, LatencySummary>,
    val frames: FrameStats,
    val callbackRate: CallbackRate,
    val counters: ReportCounters,
    val memory: MemoryReport,
    val workspaces: List<WorkspaceCounters> = emptyList(),
)

/**
 * JSON diagnostics for load runs (§17). [start] samples resident memory every second and writes the file every
 * 10 s; [write] is also called on exit. Enabled with `-Dmqttdiscover.report=<path>`.
 */
class DiagnosticsReport(
    private val latency: LatencyRecorder,
    private val frames: FrameStallRecorder,
    private val callbacks: CallbackRateRecorder,
    private val status: () -> StatusCounters,
    private val memory: () -> Long? = ProcessMemory::residentBytes,
    private val clock: () -> Instant = Instant::now,
    /** Status per open workspace, keyed by profile ID (D34). */
    private val workspaces: () -> Map<String, StatusCounters> = { emptyMap() },
) {
    private val environment by lazy(::environmentInfo)
    private val samples = ArrayDeque<MemorySample>()
    private var peak: Long? = null
    private var current: Long? = null

    @Synchronized
    fun sample() {
        val r = memory() ?: return
        current = r
        peak = maxOf(peak ?: r, r)
        samples.addLast(MemorySample(clock().toString(), r))
        if (samples.size > MAX_SAMPLES) samples.removeFirst()
    }

    fun snapshot(): ReportDocument {
        val s = status()
        val counters = ReportCounters(
            received = callbacks.snapshot().total,
            processed = s.processed,
            ingressLoss = s.ingressLoss,
            payloadsRejected = s.payloadsRejected,
            latestPayloadsDropped = s.latestPayloadsDropped,
            historyEvicted = s.evicted,
            untrackedDeliveries = s.untrackedDeliveries,
            historyCount = s.historyCount,
            historyBytes = s.historyBytes,
            queuedCount = s.queuedCount,
            queuedBytes = s.queuedBytes,
            displayLagMs = s.displayLagMs,
        )
        val mem = synchronized(this) { MemoryReport(peak, current, samples.toList()) }
        return ReportDocument(
            writtenAt = clock().toString(),
            environment = environment,
            latency = latency.snapshot().mapKeys { it.key.name },
            frames = frames.snapshot(),
            callbackRate = callbacks.snapshot(),
            counters = counters,
            memory = mem,
            workspaces = workspaces().map { (id, w) ->
                WorkspaceCounters(
                    id,
                    w.processed,
                    w.ingressLoss,
                    w.payloadsRejected,
                    w.untrackedDeliveries,
                    w.historyCount,
                    w.queuedCount,
                    w.displayLagMs,
                )
            },
        )
    }

    fun write(path: Path) {
        val dir = path.toAbsolutePath().parent.also(Files::createDirectories)
        // A unique name, so the periodic write and the shutdown-hook write never share a temporary file.
        val tmp = Files.createTempFile(dir, "${path.fileName}.", ".tmp")
        MAPPER.writeValue(tmp.toFile(), snapshot())
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun start(scope: CoroutineScope, path: Path, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        scope.launch(dispatcher) {
            var n = 0
            while (isActive) {
                delay(1_000)
                sample()
                if (++n % 10 == 0) {
                    try {
                        write(path)
                    } catch (e: IOException) {
                        // Windows refuses the replace while a reader has the report open; the next write retries.
                        LOG.warnf("Diagnostics report not written to %s: %s", path, e.message)
                    }
                }
            }
        }
    }

    internal companion object {
        /** Twelve hours at one sample per second. */
        const val MAX_SAMPLES = 43_200
        val MAPPER = jacksonObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)

        fun environmentInfo(): EnvironmentInfo {
            val hw = SystemInfo().hardware
            return EnvironmentInfo(
                osName = System.getProperty("os.name"),
                osVersion = System.getProperty("os.version"),
                osArch = System.getProperty("os.arch"),
                availableProcessors = Runtime.getRuntime().availableProcessors(),
                cpuModel = hw.processor.processorIdentifier.name.trim(),
                totalMemoryBytes = hw.memory.total,
                javaVersion = System.getProperty("java.version"),
                javaVendor = System.getProperty("java.vendor"),
                jvmArgs = ManagementFactory.getRuntimeMXBean().inputArguments,
                maxHeapBytes = Runtime.getRuntime().maxMemory(),
                appVersion = BuildInfo.version,
                hivemqClientVersion = BuildInfo.hivemqClientVersion,
            )
        }
    }
}

private val LOG: Logger = Logger.getLogger(DiagnosticsReport::class.java)
