package app.mqttdiscover.export

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.rec
import java.nio.file.Path
import java.time.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportMarkdownTest {
    private val t1 = Instant.parse("2026-11-28T10:44:00Z")
    private val t2 = Instant.parse("2026-11-28T10:45:30Z")
    private val exportedAt = Instant.parse("2026-11-28T11:00:00Z")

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
    private val noGaps = StatusCounters(0.0, 10, 0, 0, ingressLoss = 0, payloadsRejected = 0, untrackedDeliveries = 0, displayLagMs = 0)

    private fun request(scope: ExportScope = ExportScope.Topic("plant/a"), g: StatusCounters? = gaps) =
        ExportRequest(scope, ExportMode.SHARING_MARKDOWN, Path.of("out.md"), ExportSource.of(profile), g)

    private fun at(r: MessageRecord, time: Instant = t1, qos: Qos = Qos.AT_LEAST_ONCE, retain: Boolean = true) =
        r.copy(receivedAt = time, qos = qos, retain = retain)

    private fun header(records: List<MessageRecord>, g: StatusCounters? = gaps) =
        StringBuilder().also { ExportMarkdown.header(it, request(g = g), records, exportedAt) }.toString()

    private fun message(r: MessageRecord): Pair<String, Boolean> {
        val sb = StringBuilder()
        val held = ExportMarkdown.message(sb, r)
        return sb.toString() to held
    }

    /** The content of the first fenced block in [s], without the fence lines. */
    private fun block(s: String): String {
        val lines = s.lines()
        val open = lines.indexOfFirst { it.startsWith("```") }
        val fence = lines[open].takeWhile { it == '`' }
        val close = (open + 1 until lines.size).first { lines[it] == fence }
        return lines.subList(open + 1, close).joinToString("\n")
    }

    @Test
    fun `header names source, scope, counts, time range and gaps`() {
        val h = header(listOf(at(rec("plant/a", "1"), t1), at(rec("plant/a", "2"), t2)))
        assertTrue(h.startsWith("# Export: plant/a\n"), h)
        listOf(
            "| Environment | staging |",
            "| Broker | mqtt.staging.internal:8883 |",
            "| Transport | TCP, mTLS |",
            "| MQTT version | 5 |",
            "| Subscriptions | plant/\\# |",
            "| Scope | topic plant/a |",
            "| Messages | 2 |",
            "| Time range | 2026-11-28T10:44:00Z → 2026-11-28T10:45:30Z |",
            "| Exported at | 2026-11-28T11:00:00Z |",
            "| Missing messages | 5 evicted from history, 2 dropped before processing, 1 payload rejected " +
                "(counted since session start or last clear) |",
        ).forEach { assertTrue(h.contains(it), "missing $it in\n$h") }
        assertTrue(h.contains("| App version | "), h)
    }

    @Test
    fun `header says none when nothing is missing`() {
        val h = header(listOf(at(rec("plant/a", "1"))), noGaps)
        assertTrue(h.contains("| Missing messages | none |"), h)
    }

    @Test
    fun `header never contains client ID or username`() {
        val h = header(listOf(at(rec("plant/a", "1"))))
        assertFalse(h.contains("secret-client-42"))
        assertFalse(h.contains("user-7"))
    }

    @Test
    fun `message heading names time and topic, then QoS, retain and size`() {
        val (m, held) = message(at(rec("plant/a", "payload"), t1, Qos.AT_LEAST_ONCE, retain = true))
        assertTrue(held)
        assertTrue(m.startsWith("## 2026-11-28T10:44:00Z · plant/a\n\nQoS 1 · retained · 7 bytes\n"), m)
        val (n, _) = message(at(rec("plant/a", "x"), t1, Qos.AT_MOST_ONCE, retain = false))
        assertTrue(n.contains("QoS 0 · not retained · 1 byte\n"), n)
    }

    @Test
    fun `JSON payload is pretty-printed in a json fence`() {
        val (m, _) = message(at(rec("plant/a", """{"a":1}""")))
        assertTrue(m.contains("```json\n{\n  \"a\": 1\n}\n```"), m)
    }

    @Test
    fun `text payload is in a plain fence`() {
        val (m, _) = message(at(rec("plant/a", "hello world")))
        assertTrue(m.contains("```\nhello world\n```"), m)
    }

    @Test
    fun `binary payload is not shown`() {
        val (m, held) = message(at(rec("plant/a", payload = byteArrayOf(0xff.toByte(), 0xfe.toByte()))))
        assertTrue(held)
        assertTrue(m.contains("Binary payload, 2 bytes, not shown."), m)
        assertFalse(m.contains("```"), m)
    }

    @Test
    fun `missing payload is named and reported`() {
        val (m, held) = message(at(rec("plant/a", text = null, size = 12)))
        assertFalse(held)
        assertTrue(m.contains("Payload no longer in history."), m)
        assertFalse(m.contains("```"), m)
    }

    @Test
    fun `fence is longer than any backtick run in the payload`() {
        val (m, _) = message(at(rec("plant/a", "a ```` b")))
        assertTrue(m.contains("`````\na ```` b\n`````"), m)
    }

    @Test
    fun `long payload is shortened at a line boundary`() {
        val text = (0 until 2_000).joinToString("") { "line-%04d\n".format(it) }
        assertEquals(20_000, text.length)
        val (m, _) = message(at(rec("plant/a", text)))
        val shown = block(m)
        val bytes = shown.encodeToByteArray().size
        assertTrue(bytes <= ExportMarkdown.SHORTEN_BYTES, "$bytes")
        assertTrue(shown.lines().all { it.matches(Regex("line-\\d{4}")) }, "partial line")
        val shownBytes = (shown + "\n").encodeToByteArray().size
        assertTrue(
            m.contains(
                "… shortened: ${"%,d".format(Locale.US, shownBytes)} of 20,000 bytes shown. The JSON Lines export has the full payload.",
            ),
            m.takeLast(300),
        )
    }

    @Test
    fun `an early newline does not shrink the shortened excerpt`() {
        val (m, _) = message(at(rec("plant/a", "{\n" + "a".repeat(60_000))))
        val shown = block(m)
        assertTrue(shown.encodeToByteArray().size > ExportMarkdown.SHORTEN_BYTES / 2, "only ${shown.length} chars shown")
        assertTrue(shown.encodeToByteArray().size <= ExportMarkdown.SHORTEN_BYTES)
    }

    @Test
    fun `shortening without newlines keeps whole code points`() {
        val (m, _) = message(at(rec("plant/a", "é".repeat(6_000))))
        val shown = block(m)
        assertTrue(shown.isNotEmpty() && shown.all { it == 'é' }, "broken code point")
        assertTrue(shown.encodeToByteArray().size <= ExportMarkdown.SHORTEN_BYTES)
    }

    @Test
    fun `payload over 1 MiB is not formatted`() {
        val json = "[" + (0 until 200_000).joinToString(",") { "12345" } + "]"
        assertTrue(json.length > ExportMarkdown.FORMAT_LIMIT_BYTES)
        val (m, _) = message(at(rec("plant/a", json)))
        assertFalse(m.contains("```json"), m.take(200))
        assertFalse(block(m).contains("\n  "))
        assertTrue(m.contains("… shortened:"))
    }

    @Test
    fun `topic and properties are escaped`() {
        val props = PublishProperties(userProperties = listOf(UserProperty("k|1", "v_2")))
        val (m, _) = message(at(rec("a|b*c", "x", props = props)))
        assertTrue(m.startsWith("## 2026-11-28T10:44:00Z · a\\|b\\*c\n"), m)
        assertTrue(m.contains("| k\\|1 | v\\_2 |"), m)
    }

    @Test
    fun `MQTT 5 properties are listed`() {
        val props = PublishProperties(
            contentType = "application/json",
            payloadFormat = PayloadFormat.UTF_8,
            messageExpirySeconds = 60,
            responseTopic = "reply/to",
            correlationData = Payload.takeOwnership(ByteArray(4)),
        )
        val (m, _) = message(at(rec("plant/a", "x", props = props)))
        listOf(
            "- Content type: application/json",
            "- Payload format: UTF-8",
            "- Message expiry: 60 s",
            "- Response topic: reply/to",
            "- Correlation data: 4 bytes",
        ).forEach { assertTrue(m.contains(it), "missing $it in\n$m") }
    }

    @Test
    fun `dropped properties are named`() {
        val (m, _) = message(at(rec("plant/a", "x")).copy(propertiesDropped = true))
        assertTrue(m.contains("MQTT 5 properties were not retained because of the memory limit."), m)
    }
}
