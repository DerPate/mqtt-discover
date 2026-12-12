package app.mqttdiscover.export

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.runtime.stateOwnerThread
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JsonLinesExporterTest {
    @TempDir
    lateinit var dir: Path

    private val limits = RuntimeLimits()
    private val ingress = IngressQueue(limits)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownerThread = stateOwnerThread("state-owner-test")
    private val owner = StateOwner(limits, ingress, ownerThread).also { it.start(scope) }
    private val clock = Clock.fixed(Instant.parse("2026-11-28T10:44:00Z"), ZoneOffset.UTC)
    private val mapper = ObjectMapper()

    @AfterTest
    fun close() {
        scope.cancel()
        ownerThread.close()
    }

    private fun exporter(open: (Path) -> OutputStream = { Files.newOutputStream(it) }) =
        JsonLinesExporter(owner, scope, Dispatchers.IO, clock, open)

    private suspend fun receive(vararg records: MessageRecord) {
        val before = owner.withState { history.count }
        records.forEach(ingress::offer)
        withTimeout(10_000) { while (owner.withState { history.count } < before + records.size) delay(5) }
    }

    private suspend fun ExportJob.end(): ExportProgress = withTimeout(20_000) { progress.first { it !is ExportProgress.Running } }

    private fun lines(p: Path): List<JsonNode> = p.readLines().map(mapper::readTree)

    private val profile = EnvironmentProfile(
        id = "p1",
        name = "staging",
        host = "mqtt.staging.internal",
        port = 8883,
        clientId = "secret-client-42",
        version = MqttVersion.V5,
        trust = null,
        identity = null,
        username = "user-7",
        subscriptions = listOf(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)),
        transport = Transport.Tcp,
        security = SecurityMode.MTLS,
    )
    private val gaps =
        StatusCounters(0.0, 10, 0, 0, ingressLoss = 2, payloadsRejected = 1, untrackedDeliveries = 0, evicted = 5, displayLagMs = 0)

    private fun request(scope: ExportScope, mode: ExportMode = ExportMode.SCRIPTS, name: String = "out.jsonl") =
        ExportRequest(scope, mode, dir.resolve(name), if (mode.sharing) ExportSource.of(profile) else null, gaps)

    @Test
    fun `every line parses and scripts mode has no header`() = runBlocking<Unit> {
        receive(rec("plant/a", "1"), rec("plant/a", "2"), rec("plant/b", "3"))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Subtree("plant"))).end())
        assertEquals(3, done.records)
        val l = lines(done.path)
        assertEquals(listOf("message", "message", "message"), l.map { it["kind"].asText() })
        assertEquals(listOf("1", "2", "3"), l.map { it["payload"].asText() })
        assertEquals("utf8", l[0]["payloadEncoding"].asText())
        assertEquals(0, l[0]["qos"].asInt())
        assertTrue(l[0]["receivedAt"].asText().endsWith("Z"))
    }

    @Test
    fun `topic scope exports only that exact topic`() = runBlocking<Unit> {
        receive(rec("plant/a", "1"), rec("plant/a/x", "2"))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("plant/a"))).end())
        assertEquals(listOf("plant/a"), lines(done.path).map { it["topic"].asText() })
    }

    @Test
    fun `sharing mode writes one header first with source, scope, counts and gaps`() = runBlocking<Unit> {
        receive(rec("plant/a", "1"), rec("plant/a", "2"))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("plant/a"), ExportMode.SHARING)).end())
        val l = lines(done.path)
        assertEquals(3, l.size)
        val h = l[0]
        assertEquals("header", h["kind"].asText())
        assertEquals("mqtt-discover-export", h["format"].asText())
        assertEquals(1, h["formatVersion"].asInt())
        assertEquals("staging", h["source"]["profile"].asText())
        assertEquals("mqtt.staging.internal", h["source"]["host"].asText())
        assertEquals(8883, h["source"]["port"].asInt())
        assertEquals("tcp", h["source"]["transport"].asText())
        assertEquals("mtls", h["source"]["security"].asText())
        assertEquals("5", h["source"]["mqttVersion"].asText())
        assertEquals("plant/#", h["source"]["subscriptions"][0].asText())
        assertEquals("topic", h["scope"]["kind"].asText())
        assertEquals("plant/a", h["scope"]["path"].asText())
        assertEquals(2, h["records"].asInt())
        assertEquals("2026-11-28T10:44:00Z", h["exportedAt"].asText())
        assertEquals("session start or last clear", h["gaps"]["countedSince"].asText())
        assertEquals(5, h["gaps"]["historyEvictions"].asInt())
        assertEquals(2, h["gaps"]["ingressLoss"].asInt())
        assertEquals(1, h["gaps"]["payloadsRejected"].asInt())
        assertTrue(h["gaps"]["countsIncompleteSince"].isNull)
        assertEquals(listOf("message", "message"), l.drop(1).map { it["kind"].asText() })
    }

    @Test
    fun `header never contains the client id or username`() = runBlocking<Unit> {
        receive(rec("plant/a", "1"))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("plant/a"), ExportMode.SHARING)).end())
        val text = done.path.readText()
        assertFalse("secret-client-42" in text)
        assertFalse("user-7" in text)
    }

    @Test
    fun `websocket source names its path`() {
        val ws = ExportSource.of(profile.copy(transport = Transport.WebSocket("/mqtt-ws")))
        assertEquals(Transport.WebSocket("/mqtt-ws"), ws.transport)
    }

    @Test
    fun `duplicate user properties are kept in order and properties are written`() = runBlocking<Unit> {
        val props = PublishProperties(
            contentType = "application/json",
            payloadFormat = PayloadFormat.UTF_8,
            messageExpirySeconds = 60,
            responseTopic = "reply/1",
            correlationData = Payload.takeOwnership(byteArrayOf(1, 2, 3)),
            userProperties = listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3")),
        )
        receive(rec("t", "x", props = props))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        val p = lines(done.path).single()["properties"]
        assertEquals(listOf("a=1", "a=2", "b=3"), p["userProperties"].map { "${it["name"].asText()}=${it["value"].asText()}" })
        assertEquals("application/json", p["contentType"].asText())
        assertEquals("utf8", p["payloadFormat"].asText())
        assertEquals(60, p["messageExpirySeconds"].asInt())
        assertEquals("reply/1", p["responseTopic"].asText())
        assertEquals("AQID", p["correlationDataBase64"].asText())
        assertEquals(true, lines(done.path).single()["propertiesRetained"].asBoolean())
    }

    @Test
    fun `binary payload is base64 and empty payload is an empty utf8 string`() = runBlocking<Unit> {
        receive(rec("t", payload = byteArrayOf(0xC3.toByte(), 0x28, 0x00)), rec("t", ""))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        val (bin, empty) = lines(done.path)
        assertEquals("base64", bin["payloadEncoding"].asText())
        assertEquals("wygA", bin["payload"].asText())
        assertEquals("utf8", empty["payloadEncoding"].asText())
        assertEquals("", empty["payload"].asText())
        assertEquals(0, empty["payloadSize"].asInt())
        assertTrue(bin["propertiesRetained"].isNull)
    }

    @Test
    fun `markdown sharing export writes summary then messages oldest first`() = runBlocking<Unit> {
        receive(rec("plant/a", "first-payload"), rec("plant/a", "second-payload"))
        val req = request(ExportScope.Topic("plant/a"), ExportMode.SHARING_MARKDOWN, "out.md")
        val done = assertIs<ExportProgress.Done>(exporter().start(req).end())
        assertEquals(2, done.records)
        val text = done.path.readText()
        assertTrue(text.startsWith("# Export: plant/a\n"), text)
        assertTrue(text.indexOf("first-payload") in 0 until text.indexOf("second-payload"), text)
        assertTrue(text.contains("| Environment | staging |"), text)
        assertFalse(text.contains("secret-client-42"))
        assertFalse(text.contains("user-7"))
    }

    @Test
    fun `markdown export counts unavailable payloads`() = runBlocking<Unit> {
        receive(rec("t", text = null, size = 30_000_000))
        val done = assertIs<ExportProgress.Done>(
            exporter().start(request(ExportScope.Topic("t"), ExportMode.SHARING_MARKDOWN, "out.md")).end(),
        )
        assertEquals(1, done.payloadsUnavailable)
        assertTrue(done.path.readText().contains("Payload no longer in history."))
    }

    @Test
    fun `payload not kept is marked payloadRetained false with null payload`() = runBlocking<Unit> {
        receive(rec("t", text = null, size = 30_000_000))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        val l = lines(done.path).single()
        assertEquals(false, l["payloadRetained"].asBoolean())
        assertTrue(l["payload"].isNull)
        assertTrue(l["payloadEncoding"].isNull)
        assertEquals(30_000_000, l["payloadSize"].asInt())
        assertEquals(1, done.payloadsUnavailable)
    }

    @Test
    fun `dropped properties write propertiesRetained false`() = runBlocking<Unit> {
        receive(rec("t", "x").copy(propertiesDropped = true))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        val l = lines(done.path).single()
        assertEquals(false, l["propertiesRetained"].asBoolean())
        assertTrue(l["properties"].isNull)
    }

    @Test
    fun `full disk fails and leaves no file`() = runBlocking<Unit> {
        receive(*Array(3) { rec("t", "y".repeat(2_000)) })
        val full = { p: Path ->
            val real = Files.newOutputStream(p)
            object : OutputStream() {
                var n = 0
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    n += len
                    if (n > 1_000) throw IOException("No space left on device")
                    real.write(b, off, len)
                }
                override fun close() = real.close()
            }
        }
        val failed = assertIs<ExportProgress.Failed>(exporter(full).start(request(ExportScope.Topic("t"))).end())
        assertEquals("No space left on device", failed.message)
        assertFalse(dir.resolve("out.jsonl").exists())
        assertFalse(dir.resolve("out.jsonl.part").exists())
    }

    @Test
    fun `an unexpected error while writing fails and leaves no file`() = runBlocking<Unit> {
        receive(rec("t", "1"))
        val broken = { p: Path ->
            val real = Files.newOutputStream(p)
            object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int): Unit = throw IllegalStateException("stream broke")
                override fun close() = real.close()
            }
        }
        val failed = assertIs<ExportProgress.Failed>(exporter(broken).start(request(ExportScope.Topic("t"))).end())
        assertEquals("stream broke", failed.message)
        assertFalse(dir.resolve("out.jsonl").exists())
        assertFalse(dir.resolve("out.jsonl.part").exists())
        assertEquals(0, owner.withState { ledger.countHeldBy(Holder.EXPORT) })
    }

    @Test
    fun `cancel before the export starts ends as cancelled`() = runBlocking<Unit> {
        receive(rec("t", "1"))
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val gate = CountDownLatch(1)
        executor.submit { gate.await() }
        try {
            val e = JsonLinesExporter(owner, scope, executor.asCoroutineDispatcher(), clock) { Files.newOutputStream(it) }
            val job = e.start(request(ExportScope.Topic("t")))
            job.cancel()
            gate.countDown()
            assertIs<ExportProgress.Cancelled>(job.end())
            assertFalse(dir.resolve("out.jsonl").exists())
            assertEquals(0, owner.withState { ledger.countHeldBy(Holder.EXPORT) })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `unwritable directory fails and leaves no file`() = runBlocking<Unit> {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"), "read-only directories need POSIX permissions")
        receive(rec("t", "1"))
        val ro = Files.createDirectory(dir.resolve("ro"))
        ro.toFile().setWritable(false)
        try {
            // Root (the CI containers run as root) writes regardless of permission bits.
            assumeFalse(Files.isWritable(ro), "permission bits don't restrict this user")
            val r = ExportRequest(ExportScope.Topic("t"), ExportMode.SCRIPTS, ro.resolve("out.jsonl"), null, null)
            assertIs<ExportProgress.Failed>(exporter().start(r).end())
            assertFalse(ro.resolve("out.jsonl").exists())
        } finally {
            ro.toFile().setWritable(true)
        }
    }

    @Test
    fun `cancel leaves no file and releases the records`() = runBlocking<Unit> { cancelLeavesNoFile(ExportMode.SCRIPTS, "out.jsonl") }

    @Test
    fun `cancelled markdown export leaves no file`() = runBlocking<Unit> { cancelLeavesNoFile(ExportMode.SHARING_MARKDOWN, "out.md") }

    private suspend fun cancelLeavesNoFile(mode: ExportMode, name: String) {
        receive(*Array(5) { rec("t", "z".repeat(10_000)) })
        val gate = CountDownLatch(1)
        val blocked = CountDownLatch(1)
        val slow = { p: Path ->
            val real = Files.newOutputStream(p)
            object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    blocked.countDown()
                    gate.await()
                    real.write(b, off, len)
                }
                override fun close() = real.close()
            }
        }
        val job = exporter(slow).start(request(ExportScope.Topic("t"), mode, name))
        blocked.await()
        assertEquals(5, owner.withState { ledger.countHeldBy(Holder.EXPORT) })
        job.cancel()
        gate.countDown()
        assertIs<ExportProgress.Cancelled>(job.end())
        assertFalse(dir.resolve(name).exists())
        assertFalse(dir.resolve("$name.part").exists())
        assertEquals(0, owner.withState { ledger.countHeldBy(Holder.EXPORT) })
    }

    @Test
    fun `records are released after a finished export`() = runBlocking<Unit> {
        receive(rec("t", "1"), rec("t", "2"))
        assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        assertEquals(0, owner.withState { ledger.countHeldBy(Holder.EXPORT) })
    }

    @Test
    fun `the final state is published only after the records are released`() = runBlocking<Unit> {
        receive(rec("t", "1"), rec("t", "2"))
        val gate = CountDownLatch(1)
        val gated = { p: Path ->
            gate.await()
            Files.newOutputStream(p)
        }
        val job = exporter(gated).start(request(ExportScope.Topic("t")))
        val heldAtEnd = CompletableDeferred<Int>()
        // Unconfined: the check runs on the exporter's thread the moment the final state is set, before it goes on.
        launch(Dispatchers.Unconfined) {
            job.progress.first { it !is ExportProgress.Running }
            heldAtEnd.complete(owner.withState { ledger.countHeldBy(Holder.EXPORT) })
        }
        gate.countDown()
        assertIs<ExportProgress.Done>(job.end())
        assertEquals(0, withTimeout(10_000) { heldAtEnd.await() })
    }

    @Test
    fun `empty scope reports nothing to export and writes no file`() = runBlocking<Unit> {
        receive(rec("t", "1"))
        assertEquals(ExportProgress.NothingToExport("other"), exporter().start(request(ExportScope.Subtree("other"))).end())
        assertFalse(dir.resolve("out.jsonl").exists())
    }

    @Test
    fun `an existing destination is replaced`() = runBlocking<Unit> {
        Files.writeString(dir.resolve("out.jsonl"), "old")
        receive(rec("t", "new"))
        val done = assertIs<ExportProgress.Done>(exporter().start(request(ExportScope.Topic("t"))).end())
        assertEquals("new", lines(done.path).single()["payload"].asText())
    }
}
