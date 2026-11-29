package app.mqttdiscover.export

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PropertyRetention
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.diag.BuildInfo
import app.mqttdiscover.profiles.Transport
import com.fasterxml.jackson.core.JsonGenerator
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.time.Instant

/** The JSON Lines record and header format (design §6.2, §6.3); one call writes one JSON object, no newline. */
internal object ExportLines {
    private const val DECODE_CHUNK = 8_192

    /** Writes one message line; returns false when the payload was no longer held. */
    fun message(g: JsonGenerator, r: MessageRecord): Boolean {
        g.writeStartObject()
        g.writeStringField("kind", "message")
        g.writeStringField("topic", r.topic)
        g.writeStringField("receivedAt", r.receivedAt.toString())
        g.writeNumberField("qos", r.qos.code)
        g.writeBooleanField("retain", r.retain)
        g.writeNumberField("payloadSize", r.payloadSize)
        val payload = r.payload
        g.writeBooleanField("payloadRetained", payload != null)
        if (payload == null) {
            g.writeNullField("payloadEncoding")
            g.writeNullField("payload")
        } else {
            val bytes = payload.copyBytes()
            if (isUtf8(bytes)) {
                g.writeStringField("payloadEncoding", "utf8")
                g.writeFieldName("payload")
                g.writeUTF8String(bytes, 0, bytes.size)
            } else {
                g.writeStringField("payloadEncoding", "base64")
                g.writeFieldName("payload")
                g.writeBinary(bytes)
            }
        }
        g.writeFieldName("propertiesRetained")
        when (r.propertyRetention) {
            PropertyRetention.NOT_APPLICABLE -> g.writeNull()
            PropertyRetention.RETAINED -> g.writeBoolean(true)
            PropertyRetention.NOT_RETAINED -> g.writeBoolean(false)
        }
        g.writeFieldName("properties")
        r.properties?.let { properties(g, it) } ?: g.writeNull()
        g.writeEndObject()
        return payload != null
    }

    private fun properties(g: JsonGenerator, p: PublishProperties) {
        g.writeStartObject()
        g.writeStringFieldOrNull("contentType", p.contentType)
        g.writeStringFieldOrNull(
            "payloadFormat",
            when (p.payloadFormat) {
                PayloadFormat.UNSPECIFIED -> "unspecified"
                PayloadFormat.UTF_8 -> "utf8"
                null -> null
            },
        )
        g.writeFieldName("messageExpirySeconds")
        p.messageExpirySeconds?.let(g::writeNumber) ?: g.writeNull()
        g.writeStringFieldOrNull("responseTopic", p.responseTopic)
        g.writeFieldName("correlationDataBase64")
        p.correlationData?.let { g.writeBinary(it.copyBytes()) } ?: g.writeNull()
        g.writeArrayFieldStart("userProperties")
        for (u in p.userProperties) {
            g.writeStartObject()
            g.writeStringField("name", u.name)
            g.writeStringField("value", u.value)
            g.writeEndObject()
        }
        g.writeEndArray()
        g.writeEndObject()
    }

    fun header(g: JsonGenerator, request: ExportRequest, records: List<MessageRecord>, exportedAt: Instant) {
        g.writeStartObject()
        g.writeStringField("kind", "header")
        g.writeStringField("format", "mqtt-discover-export")
        g.writeNumberField("formatVersion", 1)
        g.writeStringField("appVersion", BuildInfo.version)
        g.writeFieldName("source")
        request.source?.let { source(g, it) } ?: g.writeNull()
        g.writeObjectFieldStart("scope")
        g.writeStringField(
            "kind",
            when (request.scope) {
                is ExportScope.Topic -> "topic"
                is ExportScope.Subtree -> "subtree"
            },
        )
        g.writeStringField("path", request.scope.path)
        g.writeEndObject()
        g.writeNumberField("records", records.size)
        g.writeStringField("oldestReceivedAt", records.first().receivedAt.toString())
        g.writeStringField("newestReceivedAt", records.last().receivedAt.toString())
        g.writeStringField("exportedAt", exportedAt.toString())
        g.writeFieldName("gaps")
        val gaps = request.gaps
        if (gaps == null) {
            g.writeNull()
        } else {
            g.writeStartObject()
            g.writeStringField("countedSince", "session start or last clear")
            g.writeNumberField("historyEvictions", gaps.evicted)
            g.writeNumberField("ingressLoss", gaps.ingressLoss)
            g.writeNumberField("payloadsRejected", gaps.payloadsRejected)
            g.writeNumberField("untrackedDeliveries", gaps.untrackedDeliveries)
            g.writeStringFieldOrNull("countsIncompleteSince", gaps.countsIncompleteSince?.toString())
            g.writeEndObject()
        }
        g.writeEndObject()
    }

    private fun source(g: JsonGenerator, s: ExportSource) {
        g.writeStartObject()
        g.writeStringField("profile", s.profileName)
        g.writeStringField("host", s.host)
        g.writeNumberField("port", s.port)
        when (val t = s.transport) {
            Transport.Tcp -> g.writeStringField("transport", "tcp")

            is Transport.WebSocket -> {
                g.writeStringField("transport", "websocket")
                g.writeStringField("webSocketPath", t.path)
            }
        }
        g.writeStringField("security", s.security.name.lowercase())
        g.writeStringField(
            "mqttVersion",
            when (s.mqttVersion) {
                MqttVersion.V5 -> "5"
                MqttVersion.V3_1_1 -> "3.1.1"
            },
        )
        g.writeArrayFieldStart("subscriptions")
        s.subscriptions.forEach(g::writeString)
        g.writeEndArray()
        g.writeEndObject()
    }

    private fun JsonGenerator.writeStringFieldOrNull(name: String, value: String?) {
        if (value == null) writeNullField(name) else writeStringField(name, value)
    }

    /** Strict UTF-8 check without decoding the whole payload into one string. */
    fun isUtf8(bytes: ByteArray): Boolean {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = ByteBuffer.wrap(bytes)
        val out = CharBuffer.allocate(DECODE_CHUNK)
        var ok = true
        var done = false
        while (ok && !done) {
            val r = decoder.decode(input, out, true)
            out.clear()
            ok = !r.isError
            done = r.isUnderflow
        }
        done = false
        while (ok && !done) {
            val r = decoder.flush(out)
            out.clear()
            ok = !r.isError
            done = r.isUnderflow
        }
        return ok
    }
}
