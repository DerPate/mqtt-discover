package app.mqttdiscover.publisher

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.PayloadCodec
import app.mqttdiscover.payload.PayloadEncoding
import com.fasterxml.jackson.annotation.JsonIgnore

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
    val decoded: DecodeResult

    /** Each edit gets its own decode result. Validation and serialization share it on the worker. */
    data class Text(val text: String, val format: PayloadEncoding, val maxBytes: Int = DEFAULT_EDIT_LIMIT) : DraftPayload {
        override val decoded: DecodeResult by lazy { PayloadCodec.decode(text, format, maxBytes) }
    }

    /** Not editable: sent byte-for-byte as received. */
    data class Original(val payload: Payload, val reason: OriginalReason) : DraftPayload {
        override val decoded = DecodeResult.Valid(payload)
    }
}

private val DEFAULT_EDIT_LIMIT = RuntimeLimits().editLimitBytes

typealias TextFormat = PayloadEncoding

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
    val copiedEmptyCorrelation: Boolean = false,
) {
    @get:JsonIgnore
    val hasCorrelationData: Boolean get() = correlationText.isNotEmpty() || copiedEmptyCorrelation
}

enum class PayloadFormatChoice { OMITTED, UNSPECIFIED, UTF_8 }

enum class CorrelationEncoding { UTF8, BASE64 }

enum class DraftField { TOPIC, PAYLOAD, QOS, RETAIN, SIZE, EXPIRY, RESPONSE_TOPIC, CORRELATION, CONTENT_TYPE, USER_PROPERTY }
