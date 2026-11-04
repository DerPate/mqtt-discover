package app.mqttdiscover.publisher

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty

/** Independent, editable publish draft (spec §5, §15). Incoming messages never mutate it. */
data class PublisherDraft(
    val revision: Long,
    val profileId: String,
    val topic: String,
    val payload: DraftPayload,
    val qos: Qos,
    val retain: Boolean,
    val properties: DraftProperties,
)

sealed interface DraftPayload {
    data class Text(val text: String, val format: TextFormat) : DraftPayload

    /** Not editable: sent byte-for-byte as received. */
    data class Original(val payload: Payload, val reason: OriginalReason) : DraftPayload
}

enum class TextFormat { JSON, TEXT }

enum class OriginalReason { ABOVE_EDIT_LIMIT, NOT_UTF8 }

data class DraftProperties(
    val userProperties: List<UserProperty> = emptyList(),
    val contentType: String = "",
    val payloadFormat: PayloadFormatChoice = PayloadFormatChoice.OMITTED,
    val expiryEnabled: Boolean = false,
    val expiryText: String = "",
    val expiryCopiedFromReceived: Boolean = false,
    val responseTopic: String = "",
    val correlationText: String = "",
    val correlationEncoding: CorrelationEncoding = CorrelationEncoding.UTF8,
)

enum class PayloadFormatChoice { OMITTED, UNSPECIFIED, UTF_8 }

enum class CorrelationEncoding { UTF8, BASE64 }

enum class DraftField { TOPIC, PAYLOAD, QOS, RETAIN, SIZE, EXPIRY, RESPONSE_TOPIC, CORRELATION, CONTENT_TYPE, USER_PROPERTY }
