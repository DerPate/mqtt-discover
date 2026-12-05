package app.mqttdiscover.load

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.diag.ReportDocument
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.ProfileStore
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.workspace.WorkspaceDescriptor
import app.mqttdiscover.workspace.WorkspaceId
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists

private const val FILTER = "load/#"
private const val PROBE_TOPIC = "load/probe"
private val mapper = jacksonObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)

private class Args(argv: Array<String>) {
    val scenario: Scenario
    val broker: String?
    val tls: Path?
    val appJvmArgs: List<String>
    val appDir: Path?

    init {
        val opts = argv.drop(1).chunked(2).associate { it[0].removePrefix("--") to it.getOrElse(1) { "" } }
        val base =
            Scenarios.all[argv.firstOrNull()]
                ?: error("usage: <${Scenarios.all.keys.joinToString("|")}> [--duration PT2M] [--broker host:port --tls profiles.json]")
        scenario = opts["duration"]?.let { base.copy(duration = Duration.parse(it)) } ?: base
        broker = opts["broker"]
        tls = opts["tls"]?.let(Path::of)
        appJvmArgs = opts["app-jvm-args"].orEmpty().split(' ').filter { it.isNotBlank() }
        appDir = opts["app-dir"]?.let(Path::of)
        require((broker == null) == (tls == null)) { "--broker and --tls go together" }
    }
}

/** Broker for the run: an external one from a profiles document, or a local HiveMQ CE container with mTLS. */
private class Target(val profile: EnvironmentProfile, val generatorEndpoint: Endpoint, val description: String, val close: () -> Unit)

private fun localTarget(dir: Path): Target {
    val pki = TestPki(Files.createDirectories(dir.resolve("pki")))
    val broker = HiveMqTlsBroker(pki).start()
    val client = HiveMqTlsBroker.clientFiles(pki)
    val profile = EnvironmentProfile(
        "load", "load-local", broker.host, broker.port, "load-app", MqttVersion.V5,
        TrustConfig.CaFile(pki.caPem), IdentityReference.PemFiles(client.cert, client.key), null, emptyList(),
    )
    return Target(profile, Endpoint(broker.host, broker.plainPort, null), "local ${HiveMqTlsBroker.IMAGE}", broker::close)
}

private fun externalTarget(broker: String, profiles: Path): Target {
    val doc = (ProfileStore(profiles).load() as? ProfileLoadResult.Loaded)?.doc ?: error("$profiles is not a readable profiles document")
    val p = doc.profiles.firstOrNull { it.id == doc.lastActiveProfileId } ?: doc.profiles.first()
    require(p.username == null && (p.identity as? IdentityReference.Pkcs12) == null) {
        "load runs need an identity without a password prompt (PEM key, unencrypted) and no username"
    }
    val (host, port) = broker.split(':').let { it[0] to it[1].toInt() }
    val profile = p.copy(host = host, port = port)
    val tls = TlsMaterialLoader().load(profile, null)
    return Target(profile, Endpoint(host, port, tls), "external $broker", {})
}

private val windows = System.getProperty("os.name").startsWith("Windows")

/** JVM options the app directory's launcher passes, from `lib/app/mqtt-discover.cfg`. */
private fun launcherJvmArgs(appDir: Path): List<String> = Files.readAllLines(appDir.resolve("lib/app/mqtt-discover.cfg")).filter {
    it.startsWith("java-options=")
}.map { it.removePrefix("java-options=") }

/** Starts the app from the runner's classpath with [jvmArgs] or, with [appDir], through the packaged launcher and its bundled runtime. */
private fun launchApp(runDir: Path, jvmArgs: List<String>, appDir: Path?, extraProps: List<String> = emptyList()): Process {
    val runProps = listOf("-Dmqttdiscover.report=${runDir.resolve("report.json")}", "-Dmqttdiscover.autoconnect=true") + extraProps
    val command = if (appDir != null) {
        listOf(appDir.resolve(if (windows) "mqtt-discover.exe" else "bin/mqtt-discover").toString())
    } else {
        listOf(ProcessHandle.current().info().command().orElse("java")) + jvmArgs + runProps +
            listOf("-cp", System.getProperty("java.class.path"), "app.mqttdiscover.MainKt")
    }
    val config = runDir.resolve("config")
    val state = runDir.resolve("state")
    return ProcessBuilder(command).apply {
        // The launcher takes no JVM options on its command line; the JVM itself reads this variable.
        if (appDir != null) environment()["JAVA_TOOL_OPTIONS"] = runProps.joinToString(" ")
        environment()["XDG_CONFIG_HOME"] = config.toString()
        environment()["APPDATA"] = config.toString()
        environment()["XDG_STATE_HOME"] = state.toString()
        environment()["LOCALAPPDATA"] = state.toString()
        redirectErrorStream(true)
        redirectOutput(runDir.resolve("app.log").toFile())
    }.start()
}

private fun readReport(runDir: Path): ReportDocument? = runDir.resolve("report.json").takeIf { it.exists() }
    ?.let { runCatching { mapper.readValue<ReportDocument>(it.toFile()) }.getOrNull() }

private suspend fun awaitReport(runDir: Path, timeout: Duration, p: (ReportDocument) -> Boolean): ReportDocument? {
    val end = System.nanoTime() + timeout.toNanos()
    while (System.nanoTime() < end) {
        readReport(runDir)?.takeIf(p)?.let { return it }
        delay(1_000)
    }
    return readReport(runDir)
}

/** Leaves a shared broker (`-Pbroker`) as the run found it: later runs would otherwise get the probe and the burst set on subscribe. */
private suspend fun LoadGenerator.clearRetained(retainedPreload: Int) {
    publish(0, PROBE_TOPIC, ByteArray(0), MqttQos.AT_LEAST_ONCE, retain = true)
    for (i in 0 until retainedPreload) publish(i.toLong(), burstTopic(i), ByteArray(0), MqttQos.AT_LEAST_ONCE, retain = true)
    awaitAcknowledged()
    println("cleared ${1 + retainedPreload} retained messages")
}

private fun burstTopic(i: Int) = "load/burst/b-${i / 100}/t-$i"

/** Profile [i] of a multi-workspace run: its own client ID, and burst or normal traffic plus the readiness probe. */
private fun workspaceProfile(base: EnvironmentProfile, s: Scenario, i: Int): EnvironmentProfile {
    val traffic = if (s.burstWorkspace && i == 0) "load/burst/#" else "load/normal/#"
    return base.copy(
        id = "load-$i",
        name = "load-$i",
        clientId = "load-app-$i",
        subscriptions = listOf(SubscriptionSpec(traffic, Qos.AT_LEAST_ONCE), SubscriptionSpec(PROBE_TOPIC, Qos.AT_LEAST_ONCE)),
    )
}

/** What workspace [profileId] must have processed: the probe, plus the burst or the normal messages sent after readiness. */
private fun expectedFor(s: Scenario, profileId: String, normalSent: Long): Long =
    if (s.burstWorkspace && profileId == "load-0") 1L + s.retainedPreload else 1L + normalSent

private fun ReportDocument.allCaughtUp(s: Scenario, normalSent: Long) =
    workspaces.size == s.workspaces && workspaces.all { it.processed + it.ingressLoss >= expectedFor(s, it.profileId, normalSent) }

private fun text(size: Int): ByteArray {
    val line = "2026-11-04T10:15:30.123Z INFO line-controller pressure=4.2 bar temperature=71.3 C state=RUNNING\n".encodeToByteArray()
    return ByteArray(size) { line[it % line.size] }
}

private fun json(size: Int, pretty: Boolean): ByteArray {
    val sb = StringBuilder(size + 256).append('[')
    var i = 0
    while (sb.length < size - 200) {
        if (i > 0) sb.append(',')
        if (pretty) sb.append("\n  ")
        sb.append("{\"id\":").append(i).append(",\"device\":\"press-").append(i % 97)
            .append("\",\"values\":[1.5,2.25,3.125],\"ok\":true,\"note\":null}")
        i++
    }
    if (pretty) sb.append('\n')
    sb.append(']')
    val bytes = sb.toString().encodeToByteArray()
    return bytes + ByteArray(size - bytes.size) { ' '.code.toByte() }
}

fun main(argv: Array<String>) = runBlocking {
    val args = Args(argv)
    val s = args.scenario
    val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
    val runDir = Files.createDirectories(Path.of("build/loadtest/${s.name}-$stamp")).toAbsolutePath()
    val target = if (args.broker != null) externalTarget(args.broker, args.tls!!) else localTarget(runDir)
    val startedAt = Instant.now()
    var app: Process? = null
    var exitCode: Int? = null
    val payload = ByteArray(s.payloadBytes) { ('a'.code + it % 26).toByte() }
    try {
        val multi = s.workspaces > 1
        val profiles = if (multi) {
            (0 until s.workspaces).map { workspaceProfile(target.profile, s, it) }
        } else {
            listOf(target.profile.copy(subscriptions = listOf(SubscriptionSpec(FILTER, Qos.AT_LEAST_ONCE))))
        }
        val tabs = profiles.takeIf { multi }?.map { WorkspaceDescriptor(WorkspaceId("tab-${it.id}"), it.id) }
        ProfileStore(runDir.resolve("config/mqtt-discover/profiles.json")).save(
            ProfilesDocument(
                profiles = profiles,
                lastActiveProfileId = profiles.first().id,
                workspaces = tabs,
                selectedWorkspaceId = tabs?.first()?.id,
            ),
        )
        LoadGenerator(target.generatorEndpoint).use { gen ->
            try {
                // A retained probe tells the runner the app has subscribed: its first callback delivery.
                gen.publish(0, PROBE_TOPIC, "probe".encodeToByteArray(), MqttQos.AT_LEAST_ONCE, retain = true)
                for (i in 0 until s.retainedPreload) {
                    gen.publish(i.toLong(), burstTopic(i), payload, MqttQos.AT_LEAST_ONCE, retain = true)
                }
                gen.awaitAcknowledged()
                println("preloaded ${gen.sent.get()} retained messages (${gen.failed.get()} failed)")

                app = launchApp(runDir, args.appJvmArgs, args.appDir, if (multi) listOf("-Dmqttdiscover.cycleTabs=10") else emptyList())
                val expectedRetained = 1L + s.retainedPreload
                val ready = awaitReport(runDir, Duration.ofSeconds(90)) {
                    if (multi) {
                        it.allCaughtUp(s, 0)
                    } else {
                        it.counters.received >= if (s.retainedPreload > 0) expectedRetained else 1
                    }
                }
                println("app subscribed; callback deliveries so far: ${ready?.counters?.received}")
                val sentBefore = gen.sent.get()
                val genStart = System.nanoTime()

                when {
                    s.newTopicsPerSecond > 0 -> gen.paced(s.ratePerSecond, s.duration) { n -> "load/card/g-${n / 1_000}/t-$n" to payload }

                    s.ratePerSecond > 0 -> {
                        val large = if (s.largePayloadBytes > 0) {
                            launch {
                                delay(s.duration.toMillis() / 2)
                                listOf(
                                    "load/large/text" to text(s.largePayloadBytes),
                                    "load/large/json" to json(s.largePayloadBytes, pretty = true),
                                    "load/large/json-min" to json(s.largePayloadBytes, pretty = false),
                                ).forEachIndexed { i, (topic, bytes) ->
                                    gen.publish(i.toLong(), topic, bytes, MqttQos.AT_LEAST_ONCE)
                                    delay(5_000)
                                }
                            }
                        } else {
                            null
                        }
                        gen.paced(s.ratePerSecond, s.duration) { n ->
                            "load/normal/area-${n % s.topics / 25}/dev-${n % s.topics}" to payload
                        }
                        large?.join()
                    }

                    else -> delay(s.duration.toMillis())
                }
                gen.awaitAcknowledged()
                val genSeconds = (System.nanoTime() - genStart) / 1e9
                val expected = (ready?.counters?.received ?: 0) + (gen.sent.get() - sentBefore)
                val normalSent = gen.sent.get() - sentBefore
                awaitReport(runDir, Duration.ofSeconds(60)) {
                    if (multi) {
                        it.allCaughtUp(s, normalSent)
                    } else {
                        it.counters.received >= expected &&
                            it.counters.processed >= it.counters.received - it.counters.ingressLoss
                    }
                }

                app.destroy()
                exitCode = if (app.waitFor(30, TimeUnit.SECONDS)) app.exitValue() else app.destroyForcibly().let { null }
                val report = readReport(runDir)
                val record = RunRecord(
                    scenario = s.name,
                    startedAt = startedAt.toString(),
                    endedAt = Instant.now().toString(),
                    broker = target.description,
                    clientVersion = com.hivemq.client.mqtt.MqttClient::class.java.`package`?.implementationVersion,
                    subscription = if (multi) profiles.joinToString(" | ") { p -> p.subscriptions.joinToString { it.filter } } else FILTER,
                    subscriptionQos = 1,
                    appJvmArgs = args.appDir?.let(::launcherJvmArgs) ?: args.appJvmArgs,
                    appDir = args.appDir?.toString(),
                    appExitCode = exitCode,
                    generator = GeneratorRecord(
                        connections = gen.connections, publishQos = 0, retainedPreloadQos = 1, topics = s.topics,
                        targetRatePerSecond = s.ratePerSecond, payloadBytes = s.payloadBytes, retainedPreload = s.retainedPreload,
                        largePayloadBytes = s.largePayloadBytes, sent = gen.sent.get(), sendFailures = gen.failed.get(),
                        actualSendRatePerSecond = if (genSeconds > 0) (gen.sent.get() - sentBefore) / genSeconds else 0.0,
                    ),
                    summary = report?.let(RunRecord::summarize),
                    workspaces = report?.workspaces.orEmpty(),
                )
                mapper.writeValue(runDir.resolve("run.json").toFile(), record)
                println(mapper.writeValueAsString(record.summary))
                println("run directory: $runDir")
            } finally {
                gen.clearRetained(s.retainedPreload)
            }
        }
    } finally {
        app?.takeIf { it.isAlive }?.destroyForcibly()
        target.close()
    }
}
