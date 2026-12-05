package app.mqttdiscover.publisher

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.TopicNames
import app.mqttdiscover.core.grouped
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.JsonValidation
import app.mqttdiscover.payload.JsonValidation.isJsonLike
import app.mqttdiscover.payload.JsonValidationResult
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException

/** Field validation and serialization of a draft (spec §5). Runs off the UI thread; messages are user-facing copy. */
object DraftValidator {
    private const val MAX_UTF8 = 65_535
    private const val MAX_EXPIRY = 4_294_967_295L
    private const val PACKET_OVERHEAD = 64

    /** Throws [CancellationException] when [isActive] turns false during JSON validation. */
    fun validate(
        d: PublisherDraft,
        version: MqttVersion,
        caps: BrokerCapabilities?,
        isActive: () -> Boolean = { true },
    ): Map<DraftField, String> {
        val errors = LinkedHashMap<DraftField, String>()
        TopicNames.validateTopicName(d.topic)?.let { errors[DraftField.TOPIC] = it }
        val payload = d.payload
        payloadError(payload, isActive)?.let { errors[DraftField.PAYLOAD] = it }
        if (version == MqttVersion.V5) {
            validateProperties(d.properties, errors)
        } else if (hasProperties(d.properties)) {
            errors[DraftField.USER_PROPERTY] = "MQTT 5 properties can’t be sent on an MQTT 3.1.1 connection. Remove them to send."
        }
        if (caps != null) {
            caps.maximumQos?.let { max -> if (d.qos.code > max.code) errors[DraftField.QOS] = "This broker accepts QoS up to ${max.code}." }
            if (d.retain && caps.retainAvailable == false) errors[DraftField.RETAIN] = "This broker doesn’t support retained messages."
            caps.maximumPacketSize?.let { max ->
                val size = estimatedPacketBytes(d, version)
                if (size >
                    max
                ) {
                    errors[DraftField.SIZE] = "The message is ${size.grouped()} bytes; the broker accepts up to ${max.grouped()}."
                }
            }
        }
        return errors
    }

    fun decodedPayloadBytes(d: PublisherDraft): Int? = (d.payload.decoded as? DecodeResult.Valid)?.payload?.size

    /** Used for accepted sends and packet estimation. An invalid editor has no sendable bytes. */
    fun encodedPayloadBytes(d: PublisherDraft): Int = decodedPayloadBytes(d) ?: 0

    /** Only for a draft whose [validate] result is empty. */
    fun toRequest(d: PublisherDraft, version: MqttVersion): PublishRequest {
        val payload = requireNotNull((d.payload.decoded as? DecodeResult.Valid)?.payload) { "Invalid payload editor" }
        return PublishRequest(d.topic, payload, d.qos, d.retain, if (version == MqttVersion.V5) properties(d.properties) else null)
    }

    private fun properties(p: DraftProperties) = PublishProperties(
        contentType = p.contentType.ifEmpty { null },
        payloadFormat = when (p.payloadFormat) {
            PayloadFormatChoice.OMITTED -> null
            PayloadFormatChoice.UNSPECIFIED -> PayloadFormat.UNSPECIFIED
            PayloadFormatChoice.UTF_8 -> PayloadFormat.UTF_8
        },
        messageExpirySeconds = if (p.expiryEnabled) p.expiryText.toLong() else null,
        responseTopic = p.responseTopic.ifEmpty { null },
        correlationData = correlationBytes(p)?.let(Payload::takeOwnership),
        userProperties = p.userProperties,
    )

    private fun validateProperties(p: DraftProperties, errors: MutableMap<DraftField, String>) {
        utf8Problem(p.contentType)?.let { errors[DraftField.CONTENT_TYPE] = it }
        p.userProperties.firstNotNullOfOrNull {
            utf8Problem(it.name) ?: utf8Problem(it.value)
        }?.let { errors[DraftField.USER_PROPERTY] = it }
        if (p.expiryEnabled) {
            val n = p.expiryText.takeIf { s -> s.isNotEmpty() && s.all { it in '0'..'9' } }?.toBigInteger()
            if (n == null || n > MAX_EXPIRY.toBigInteger()) errors[DraftField.EXPIRY] = "Enter whole seconds (0 to 4,294,967,295)."
        }
        if (p.responseTopic.isNotEmpty()) {
            val problem = if (p.responseTopic.contains('+') ||
                p.responseTopic.contains('#')
            ) {
                "A response topic can’t contain wildcards."
            } else {
                TopicNames.validateTopicName(p.responseTopic)
            }
            problem?.let { errors[DraftField.RESPONSE_TOPIC] = it }
        }
        if (p.correlationText.isNotEmpty()) {
            val bytes = correlationBytes(p)
            when {
                bytes == null -> errors[DraftField.CORRELATION] = "Not valid Base64."
                bytes.size > MAX_UTF8 -> errors[DraftField.CORRELATION] = "Too long: ${bytes.size.grouped()} bytes, the limit is 65,535."
            }
        }
    }

    /** `null` when empty (omitted) or when Base64 text does not decode. */
    private fun correlationBytes(p: DraftProperties): ByteArray? {
        if (p.correlationText.isEmpty()) return if (p.copiedEmptyCorrelation) byteArrayOf() else null
        return when (p.correlationEncoding) {
            CorrelationEncoding.UTF8 -> p.correlationText.encodeToByteArray()

            CorrelationEncoding.BASE64 -> try {
                Base64.getDecoder().decode(p.correlationText)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    private fun hasProperties(p: DraftProperties) = p.userProperties.isNotEmpty() || p.contentType.isNotEmpty() ||
        p.payloadFormat != PayloadFormatChoice.OMITTED || p.expiryEnabled || p.responseTopic.isNotEmpty() || p.hasCorrelationData

    private fun utf8Problem(s: String): String? {
        val n = s.encodeToByteArray().size
        return when {
            s.contains('\u0000') -> "Can’t contain the null character (U+0000)."
            n > MAX_UTF8 -> "Too long: ${n.grouped()} bytes, the limit is 65,535."
            else -> null
        }
    }

    private fun payloadError(p: DraftPayload, isActive: () -> Boolean): String? {
        val decoded = p.decoded
        if (decoded is DecodeResult.Invalid) return decoded.error
        if (p !is DraftPayload.Text || p.format != TextFormat.JSON || p.text.isEmpty()) return null
        val r = JsonValidation.validate((decoded as DecodeResult.Valid).payload, isActive)
        if (r == JsonValidationResult.Cancelled) throw CancellationException("validation superseded")
        return if (r.isJsonLike) null else "Payload isn’t valid JSON. Fix it, or switch the format to Text to send it as is."
    }

    private fun estimatedPacketBytes(d: PublisherDraft, version: MqttVersion): Long {
        var n = encodedPayloadBytes(d).toLong() + d.topic.encodeToByteArray().size + PACKET_OVERHEAD
        if (version == MqttVersion.V5) {
            val p = d.properties
            n += p.contentType.encodeToByteArray().size + p.responseTopic.encodeToByteArray().size + (correlationBytes(p)?.size ?: 0)
            n += p.userProperties.sumOf { it.name.encodeToByteArray().size + it.value.encodeToByteArray().size + 5L }
        }
        return n
    }
}
