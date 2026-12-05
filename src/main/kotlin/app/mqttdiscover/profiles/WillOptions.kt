package app.mqttdiscover.profiles

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.TopicNames
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.PayloadCodec
import app.mqttdiscover.payload.PayloadEncoding
import com.fasterxml.jackson.annotation.JsonIgnore
import java.util.Base64

/** MQTT 5 Will properties and delay (design §3.7); empty strings and nulls mean omitted. */
data class WillProperties(
    val delaySeconds: Long? = null,
    val messageExpirySeconds: Long? = null,
    val contentType: String = "",
    val payloadFormat: PayloadFormat? = null,
    val responseTopic: String = "",
    val correlationBase64: String = "",
    val userProperties: List<UserProperty> = emptyList(),
) {
    @get:JsonIgnore
    val isEmpty: Boolean get() = this == WillProperties()
}

/** The Will the broker publishes for this client when its connection ends without a DISCONNECT. */
data class WillMessage(val request: PublishRequest, val delaySeconds: Long?)

/**
 * Opt-in Last Will of a profile (design §3.7). The payload is kept as editor text in [encoding] and decoded with the
 * same codec as the publisher, so validation and connecting see the same bytes. MQTT 5 settings on an MQTT 3.1.1
 * profile are an error, never silently dropped.
 */
data class WillOptions(
    val enabled: Boolean = false,
    val topic: String = "",
    val payload: String = "",
    val encoding: PayloadEncoding = PayloadEncoding.TEXT,
    val qos: Qos = Qos.AT_MOST_ONCE,
    val retain: Boolean = false,
    val properties: WillProperties = WillProperties(),
) {
    fun validationErrors(version: MqttVersion, editLimitBytes: Int = EDIT_LIMIT): List<FieldError> = buildList {
        if (version == MqttVersion.V3_1_1 && !properties.isEmpty) add(error(MQTT5_ONLY))
        if (!enabled) return@buildList
        if (topic.isEmpty() || TopicNames.validateTopicName(topic) != null) add(error("Enter a Will topic without wildcards."))
        (PayloadCodec.decode(payload, encoding, editLimitBytes) as? DecodeResult.Invalid)?.let { add(error("Will: ${it.error}")) }
        if (version == MqttVersion.V5) addAll(propertyErrors())
    }

    /** The Will to send, or null when disabled. Throws [IllegalArgumentException] for settings that do not validate. */
    fun toWill(version: MqttVersion): WillMessage? {
        validationErrors(version).firstOrNull()?.let { throw IllegalArgumentException(it.message) }
        if (!enabled) return null
        val bytes = (PayloadCodec.decode(payload, encoding, EDIT_LIMIT) as DecodeResult.Valid).payload
        val props = properties.takeIf { version == MqttVersion.V5 }?.let { p ->
            PublishProperties(
                contentType = p.contentType.ifEmpty { null },
                payloadFormat = p.payloadFormat,
                messageExpirySeconds = p.messageExpirySeconds,
                responseTopic = p.responseTopic.ifEmpty { null },
                correlationData = p.correlationBase64.ifEmpty { null }?.let { Payload.takeOwnership(Base64.getDecoder().decode(it)) },
                userProperties = p.userProperties,
            )
        }
        return WillMessage(PublishRequest(topic, bytes, qos, retain, props), properties.delaySeconds.takeIf { version == MqttVersion.V5 })
    }

    private fun propertyErrors(): List<FieldError> = buildList {
        val p = properties
        if (listOfNotNull(p.delaySeconds, p.messageExpirySeconds).any { it !in UNSIGNED_32 }) {
            add(error("Will delay and message expiry must be unsigned 32-bit intervals."))
        }
        if (p.responseTopic.isNotEmpty() && TopicNames.validateTopicName(p.responseTopic) != null) {
            add(error("Enter a Will response topic without wildcards."))
        }
        if (p.correlationBase64.isNotEmpty() && !isBase64(p.correlationBase64)) add(error("Will correlation data must be Base64."))
    }

    private companion object {
        const val FIELD = "will"
        const val EDIT_LIMIT = 1_000_000
        const val MQTT5_ONLY = "Remove the MQTT 5 Will properties and delay, or switch back to MQTT 5."
        val UNSIGNED_32 = 0L..4_294_967_295L

        fun error(message: String) = FieldError(FIELD, message)

        fun isBase64(s: String) = PayloadCodec.decode(s, PayloadEncoding.BASE64, Int.MAX_VALUE) is DecodeResult.Valid
    }
}
