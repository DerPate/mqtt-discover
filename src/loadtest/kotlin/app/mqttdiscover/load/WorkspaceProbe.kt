package app.mqttdiscover.load

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.mqttdiscover.AppGraph
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.diag.ProcessMemory
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportProgress
import app.mqttdiscover.export.ExportRequest
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.payload.EncodedPayloadRows
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.ui.inspect.EncodedPayloadViewer
import app.mqttdiscover.workspace.BrokerClientKey
import app.mqttdiscover.workspace.OpenResult
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceRuntime
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.seconds

/**
 * In-process workspace measurements for task 17, against a local HiveMQ CE container.
 * `large`: four workspaces, one 25 MB message each plus small traffic, pins, original drafts, exports and comparisons,
 * then the visible workspace's 25 MB payload scrolled as Hex and Base64. `cycles`: 100 open/connect/receive/close
 * cycles, checking threads, tabs, client-ID leases and every shared limit return to their baseline.
 * Usage: `./gradlew workspaceProbe -Pmode=large|cycles`.
 */
fun main(args: Array<String>) = runBlocking {
    val mode = args.getOrElse(0) { "large" }
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
    val runDir = Files.createDirectories(Path.of("build/loadtest/workspaces-$mode-$stamp")).toAbsolutePath()
    val broker = HiveMqTlsBroker(TestPki(Files.createDirectories(runDir.resolve("pki")))).start()
    val graph = AppGraph(configFile = runDir.resolve("config/profiles.json"), reportPath = null, autoConnect = false)
    try {
        val result = if (mode == "cycles") cycles(graph, broker, args.getOrElse(1) { "100" }.toInt()) else large(graph, broker, runDir)
        jacksonObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(runDir.resolve("probe.json").toFile(), result)
        println("RESULT $result")
        println("run directory: $runDir")
    } finally {
        graph.shutdown()
        broker.close()
    }
}

private fun profile(broker: HiveMqTlsBroker, i: Int, filter: String) = EnvironmentProfile(
    "ws-$i", "ws-$i", broker.host, broker.plainPort, "probe-$i-${System.nanoTime()}", MqttVersion.V5,
    TrustConfig.SystemStore, null, null, listOf(SubscriptionSpec(filter, Qos.AT_LEAST_ONCE)), security = SecurityMode.NONE,
)

private suspend fun AppGraph.connected(p: EnvironmentProfile): WorkspaceRuntime {
    val w = (workspaces.open(p.id) as OpenResult.Opened).runtime
    w.initializeProfile(p)
    w.connections.connect(p)
    withTimeout(30.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
    withTimeout(30.seconds) {
        w.subscriptions.subscriptions.first { l -> l.isNotEmpty() && l.all { it.status is SubscriptionStatus.Active } }
    }
    return w
}

private fun publish(broker: HiveMqTlsBroker, messages: List<Pair<String, ByteArray>>) = broker.helperClient().let { h ->
    try {
        for ((topic, bytes) in messages) h.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).payload(bytes).send()
    } finally {
        h.disconnect()
    }
}

private fun rss() = ProcessMemory.residentBytes() ?: 0L

private class Peak {
    var bytes = 0L
    fun sample() = rss().also { bytes = maxOf(bytes, it) }
}

data class LargeResult(
    val workspaces: Int,
    val messagesPerWorkspace: Int,
    val largeBytes: Int,
    val storageBytesUsed: Long,
    val storageBytesCap: Long,
    val pinned: Int,
    val exportedLines: List<Int>,
    val comparisonsReady: Int,
    val hexRows: Int,
    val base64Rows: Int,
    val scrollFrames: Int,
    val peakResidentBytes: Long,
    val endResidentBytes: Long,
    val seconds: Long,
)

@OptIn(ExperimentalComposeUiApi::class)
private suspend fun large(graph: AppGraph, broker: HiveMqTlsBroker, runDir: Path): LargeResult {
    val start = System.nanoTime()
    val peak = Peak()
    val n = 4
    val small = 200
    val largeBytes = 25_000_000
    val profiles = (0 until n).map { profile(broker, it, "probe/ws-$it/#") }
    graph.profileStore.save(ProfilesDocument(profiles = profiles, lastActiveProfileId = profiles.first().id))
    graph.workspaces.updateProfiles(profiles.map { it.id })
    val ws = profiles.map { graph.connected(it) }
    for (i in 0 until n) {
        publish(broker, (0 until small).map { "probe/ws-$i/dev-${it % 20}" to """{"seq":$it,"v":${it * 0.5}}""".encodeToByteArray() })
        publish(broker, listOf("probe/ws-$i/large" to ByteArray(largeBytes) { b -> ('a'.code + b % 26).toByte() }))
        peak.sample()
    }
    for (w in ws) withTimeout(120.seconds) { w.uiBridge.revisions.first { it.status.processed >= small + 1L } }
    peak.sample()

    var pinned = 0
    val exported = mutableListOf<Int>()
    var compared = 0
    ws.forEachIndexed { i, w ->
        val large = w.stateOwner.withState { history.forTopic("probe/ws-$i/large").first() }
        w.publisher.copyFrom(large, editBinary = true)
        val older = w.stateOwner.withState { history.forTopic("probe/ws-$i/dev-1") }
        w.stateOwner.select("probe/ws-$i/dev-1")
        w.stateOwner.pin(older.last().receiveId)
        pinned++
        val file = runDir.resolve("export-$i.jsonl")
        val job = w.exporter.start(ExportRequest(ExportScope.Subtree("probe/ws-$i"), ExportMode.SCRIPTS, file, null, null))
        withTimeout(120.seconds) { job.progress.first { it !is ExportProgress.Running } }
        exported += Files.readAllLines(file).size
        w.compareJobs.show(older[0], older[1], CompareAgainst.PREVIOUS, 1)
        if (withTimeout(60.seconds) {
                w.compareJobs.view.first { it is CompareView.Ready || it is CompareView.Declined }
            } is CompareView.Ready
        ) {
            compared++
        }
        peak.sample()
    }

    // The visible workspace scrolls its 25 MB payload in both byte views, as the viewer probe does for text.
    val visible = ws.first().stateOwner.withState { history.forTopic("probe/ws-0/large").first() }
    var frames = 0
    val rows = mutableListOf<Int>()
    for (encoding in listOf(PayloadEncoding.HEX, PayloadEncoding.BASE64)) {
        val encoded = EncodedPayloadRows(visible.payload!!, encoding)
        rows += encoded.rowCount
        val view = PayloadView.Bytes(1, visible, encoded, binary = false)
        val scene = ImageComposeScene(1200, 900, Density(1.5f)) { EncodedPayloadViewer(view) }
        val t0 = System.nanoTime()
        repeat(1_500) { f ->
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(600f, 450f), scrollDelta = Offset(0f, 20f))
            scene.render(System.nanoTime() - t0).close()
            frames++
            if (f % 250 == 0) peak.sample()
        }
        scene.close()
    }
    return LargeResult(
        workspaces = n,
        messagesPerWorkspace = small + 1,
        largeBytes = largeBytes,
        storageBytesUsed = graph.resourceBudget.used(ResourceKind.STORAGE_BYTES),
        storageBytesCap = graph.limits.payloadBudgetBytes,
        pinned = pinned,
        exportedLines = exported,
        comparisonsReady = compared,
        hexRows = rows[0],
        base64Rows = rows[1],
        scrollFrames = frames,
        peakResidentBytes = peak.bytes,
        endResidentBytes = rss(),
        seconds = (System.nanoTime() - start) / 1_000_000_000,
    )
}

data class CycleResult(
    val cycles: Int,
    val baselineThreads: Int,
    val endThreads: Int,
    val openTabsAtEnd: Int,
    val leasesAtEnd: Int,
    val reservedAtEnd: Map<String, Long>,
    val residentBytesEvery10Cycles: List<Long>,
    val threadsEvery10Cycles: List<Int>,
    val committedHeapEvery10Cycles: List<Long>,
    val directBytesEvery10Cycles: List<Long>,
    val threadGroupsAtBaseline: Map<String, Int>,
    val threadGroupsAtEnd: Map<String, Int>,
    val heapUsedAtEnd: Long,
    /** Native Memory Tracking committed KB per category (Java Heap excluded) after warm-up and at the end; empty without NMT. */
    val nativeCommittedKbAfterWarmup: Map<String, Long>,
    val nativeCommittedKbAtEnd: Map<String, Long>,
    val seconds: Long,
)

private const val WARMUP_CYCLES = 20
private val NMT_CATEGORY = Regex("""-\s+([A-Za-z][A-Za-z ]+?) \(reserved=\d+KB, committed=(\d+)KB""")

/** `jcmd VM.native_memory summary` in process; needs `-XX:NativeMemoryTracking=summary` (`-Pnmt`). */
private fun nativeCommittedKb(): Map<String, Long> = runCatching {
    val server = ManagementFactory.getPlatformMBeanServer()
    val name = javax.management.ObjectName("com.sun.management:type=DiagnosticCommand")
    val text = server.invoke(name, "vmNativeMemory", arrayOf<Any>(arrayOf("summary")), arrayOf(Array<String>::class.java.name)) as String
    NMT_CATEGORY.findAll(text).associate { it.groupValues[1].trim() to it.groupValues[2].toLong() }.filterKeys { it != "Java Heap" }
}.getOrDefault(emptyMap())

/** Live threads by name with digits removed, so pool members group together. */
private fun threadGroups(): Map<String, Int> =
    Thread.getAllStackTraces().keys.groupingBy { it.name.replace(Regex("[0-9]+"), "#") }.eachCount().toSortedMap()

private suspend fun cycles(graph: AppGraph, broker: HiveMqTlsBroker, total: Int): CycleResult {
    val start = System.nanoTime()
    val p = profile(broker, 0, "cycle/#")
    graph.profileStore.save(ProfilesDocument(profiles = listOf(p), lastActiveProfileId = p.id))
    graph.workspaces.updateProfiles(listOf(p.id))
    val threads = ManagementFactory.getThreadMXBean()
    var baseline = 0
    var baselineGroups = emptyMap<String, Int>()
    var nativeAfterWarmup = emptyMap<String, Long>()
    val trend = mutableListOf<Long>()
    val threadTrend = mutableListOf<Int>()
    val heapTrend = mutableListOf<Long>()
    val directTrend = mutableListOf<Long>()
    val direct = ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean::class.java).first { it.name == "direct" }
    for (c in 1..total) {
        val w = graph.connected(p)
        publish(broker, (0 until 50).map { "cycle/t-${it % 5}" to ByteArray(1_024) })
        withTimeout(30.seconds) { w.uiBridge.revisions.first { it.status.processed >= 50 } }
        graph.workspaces.close(w.id)
        if (c == 1) {
            System.gc()
            baseline = threads.threadCount
            baselineGroups = threadGroups()
        }
        if (c == WARMUP_CYCLES) nativeAfterWarmup = nativeCommittedKb()
        if (c % 10 == 0) {
            trend += rss()
            threadTrend += threads.threadCount
            heapTrend += ManagementFactory.getMemoryMXBean().heapMemoryUsage.committed
            directTrend += direct.memoryUsed
        }
    }
    System.gc()
    Thread.sleep(2_000)
    return CycleResult(
        cycles = total,
        baselineThreads = baseline,
        endThreads = threads.threadCount,
        openTabsAtEnd = graph.workspaces.state.value.descriptors.size,
        leasesAtEnd = if (graph.identities.owner(BrokerClientKey.of(p.host, p.port, p.clientId)) == null) 0 else 1,
        reservedAtEnd = ResourceKind.entries.associate { it.name to graph.resourceBudget.used(it) },
        residentBytesEvery10Cycles = trend,
        threadsEvery10Cycles = threadTrend,
        committedHeapEvery10Cycles = heapTrend,
        directBytesEvery10Cycles = directTrend,
        threadGroupsAtBaseline = baselineGroups,
        threadGroupsAtEnd = threadGroups(),
        heapUsedAtEnd = ManagementFactory.getMemoryMXBean().heapMemoryUsage.used,
        nativeCommittedKbAfterWarmup = nativeAfterWarmup,
        nativeCommittedKbAtEnd = nativeCommittedKb(),
        seconds = (System.nanoTime() - start) / 1_000_000_000,
    )
}
