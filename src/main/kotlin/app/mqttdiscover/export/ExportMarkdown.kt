package app.mqttdiscover.export

import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.grouped
import app.mqttdiscover.diag.BuildInfo
import app.mqttdiscover.payload.FormatResult
import app.mqttdiscover.payload.JsonStreamFormatter
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.runtime.StatusCounters
import java.time.Instant

/**
 * The readable sharing export (D41): a summary table with the facts of the JSON Lines header, then one section per
 * message. Binary payloads are not shown and long ones are shortened, so the file stays readable.
 */
internal object ExportMarkdown {
    /** Payloads above this many UTF-8 bytes (after formatting) are cut at a line boundary. */
    const val SHORTEN_BYTES = 10_240

    /** JSON payloads up to this size are pretty-printed; larger ones are shown raw (D4's view-only limit). */
    const val FORMAT_LIMIT_BYTES = 1_048_576

    private const val FORMAT_BUDGET_BYTES = FORMAT_LIMIT_BYTES * 4
    private const val MIN_FENCE = 3
    private val backticks = Regex("`+")
    private val special = Regex("""[\\|*_`\[\]<>#]""")

    fun header(out: Appendable, request: ExportRequest, records: List<MessageRecord>, exportedAt: Instant) {
        out.append("# Export: ").append(esc(request.scope.path)).append("\n\n")
        out.append("| Field | Value |\n| --- | --- |\n")
        row(out, "App version", BuildInfo.version)
        request.source?.let { s ->
            row(out, "Environment", s.profileName)
            row(out, "Broker", "${s.host}:${s.port}")
            row(out, "Transport", connection(s))
            row(
                out,
                "MQTT version",
                when (s.mqttVersion) {
                    MqttVersion.V5 -> "5"
                    MqttVersion.V3_1_1 -> "3.1.1"
                },
            )
            row(out, "Subscriptions", s.subscriptions.ifEmpty { listOf("none") }.joinToString(", "))
        }
        val kind = when (request.scope) {
            is ExportScope.Topic -> "topic"
            is ExportScope.Subtree -> "subtree"
        }
        row(out, "Scope", "$kind ${request.scope.path}")
        row(out, "Messages", records.size.grouped())
        row(out, "Time range", "${records.first().receivedAt} → ${records.last().receivedAt}")
        row(out, "Exported at", exportedAt.toString())
        request.gaps?.let { row(out, "Missing messages", missing(it)) }
        out.append('\n')
    }

    /** Writes one message section; returns false when the payload was no longer held. */
    fun message(out: Appendable, r: MessageRecord): Boolean {
        out.append("## ").append(r.receivedAt.toString()).append(" · ").append(esc(r.topic)).append("\n\n")
        out.append("QoS ${r.qos.code} · ${if (r.retain) "retained" else "not retained"} · ${bytes(r.payloadSize.toLong())}\n\n")
        val payload = r.payload
        if (payload == null) {
            out.append("Payload no longer in history.\n\n")
        } else {
            payload(out, payload.copyBytes())
        }
        if (r.propertiesDropped) {
            out.append("MQTT 5 properties were not retained because of the memory limit.\n\n")
        } else {
            r.properties?.let { properties(out, it) }
        }
        return payload != null
    }

    private fun payload(out: Appendable, raw: ByteArray) {
        if (!ExportLines.isUtf8(raw)) {
            out.append("Binary payload, ${bytes(raw.size.toLong())}, not shown.\n\n")
            return
        }
        val formatted = if (raw.size <= FORMAT_LIMIT_BYTES) {
            (JsonStreamFormatter.format(ByteArraySource(raw), FORMAT_BUDGET_BYTES) { true } as? FormatResult.Formatted)
                ?.output?.let { it.copyRange(0, it.size) }
        } else {
            null
        }
        val text = formatted ?: raw
        val shown = if (text.size > SHORTEN_BYTES) text.copyOfRange(0, cut(text)) else text
        val body = shown.decodeToString().removeSuffix("\n")
        val fence = "`".repeat(maxOf(MIN_FENCE, (backticks.findAll(body).maxOfOrNull { it.value.length } ?: 0) + 1))
        out.append(fence).append(if (formatted != null) "json" else "").append('\n')
        out.append(body).append('\n').append(fence).append("\n\n")
        if (shown.size < text.size) {
            out.append("… shortened: ${shown.size.grouped()} of ${text.size.grouped()} bytes shown. ")
                .append("The JSON Lines export has the full payload.\n\n")
        }
    }

    /**
     * End index of the shortened text: after the last newline below the limit when that keeps at least half of it, else
     * at a code-point boundary, so an early line break can't leave only a line or two.
     */
    private fun cut(text: ByteArray): Int {
        val newline = (SHORTEN_BYTES - 1 downTo SHORTEN_BYTES / 2).firstOrNull { text[it] == '\n'.code.toByte() }
        if (newline != null) return newline + 1
        var end = SHORTEN_BYTES
        while (end > 0 && text[end].toInt() and CONTINUATION_MASK == CONTINUATION_BITS) end--
        return end
    }

    private fun properties(out: Appendable, p: PublishProperties) {
        val lines = buildList {
            p.contentType?.let { add("Content type: ${esc(it)}") }
            p.payloadFormat?.let {
                add(
                    "Payload format: " +
                        when (it) {
                            PayloadFormat.UTF_8 -> "UTF-8"
                            PayloadFormat.UNSPECIFIED -> "unspecified"
                        },
                )
            }
            p.messageExpirySeconds?.let { add("Message expiry: $it s") }
            p.responseTopic?.let { add("Response topic: ${esc(it)}") }
            p.correlationData?.let { add("Correlation data: ${bytes(it.size.toLong())}") }
        }
        if (lines.isEmpty() && p.userProperties.isEmpty()) return
        out.append("MQTT 5 properties:\n\n")
        lines.forEach { out.append("- ").append(it).append('\n') }
        if (lines.isNotEmpty()) out.append('\n')
        if (p.userProperties.isNotEmpty()) {
            out.append("| User property | Value |\n| --- | --- |\n")
            p.userProperties.forEach { out.append("| ").append(esc(it.name)).append(" | ").append(esc(it.value)).append(" |\n") }
            out.append('\n')
        }
    }

    private fun missing(g: StatusCounters): String {
        val parts = buildList {
            if (g.evicted > 0) add("${g.evicted.grouped()} evicted from history")
            if (g.ingressLoss > 0) add("${g.ingressLoss.grouped()} dropped before processing")
            if (g.payloadsRejected > 0) add("${g.payloadsRejected.grouped()} ${plural(g.payloadsRejected, "payload")} rejected")
            if (g.untrackedDeliveries > 0) add("${g.untrackedDeliveries.grouped()} deliveries to untracked topics")
            g.countsIncompleteSince?.let { add("counts incomplete since $it") }
        }
        return if (parts.isEmpty()) "none" else parts.joinToString(", ") + " (counted since session start or last clear)"
    }

    private fun row(out: Appendable, name: String, value: String) {
        out.append("| ").append(name).append(" | ").append(esc(value)).append(" |\n")
    }

    private fun connection(s: ExportSource): String {
        val transport = when (val t = s.transport) {
            Transport.Tcp -> "TCP"
            is Transport.WebSocket -> "WebSocket (${t.path})"
        }
        val security = when (s.security) {
            SecurityMode.NONE -> "no TLS"
            SecurityMode.TLS -> "TLS"
            SecurityMode.MTLS -> "mTLS"
        }
        return "$transport, $security"
    }

    private fun bytes(n: Long) = "${n.grouped()} ${plural(n, "byte")}"

    private fun plural(n: Long, word: String) = if (n == 1L) word else "${word}s"

    /** Escapes Markdown syntax and keeps a value on one line, for headings and table cells. */
    private fun esc(s: String) = s.replace(special) { "\\" + it.value }.replace(Regex("[\r\n]+"), " ")

    private const val CONTINUATION_MASK = 0xC0
    private const val CONTINUATION_BITS = 0x80
}
