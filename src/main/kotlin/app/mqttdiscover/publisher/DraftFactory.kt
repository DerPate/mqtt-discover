package app.mqttdiscover.publisher

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PropertyRetention
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.strictUtf8
import app.mqttdiscover.payload.JsonValidation
import app.mqttdiscover.payload.JsonValidation.isJsonLike
import app.mqttdiscover.payload.JsonValidationResult
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

/** Builds independent drafts (spec §5 Copy from incoming, Empty payloads and retained-message clearing). */
class DraftFactory(private val limits: RuntimeLimits) {
    private val revisions = AtomicLong()

    fun blank(profileId: String) = PublisherDraft(
        revisions.incrementAndGet(),
        profileId,
        "",
        DraftPayload.Text("", TextFormat.JSON),
        Qos.AT_LEAST_ONCE,
        false,
        DraftProperties(),
    )

    /**
     * Retain is turned off (spec §5 proposed default); the record's payload must still be kept. Pure worker operation:
     * JSON recognition reads tokens only and throws [CancellationException] once [isActive] turns false.
     */
    fun copyFrom(r: MessageRecord, profileId: String, isActive: () -> Boolean = { true }): PublisherDraft {
        val payload = requireNotNull(r.payload) { "the payload of ${r.receiveId} was not kept" }
        // An incomplete source must never become a complete-looking replay (D24).
        require(r.propertyRetention != PropertyRetention.NOT_RETAINED) { "the MQTT 5 properties of ${r.receiveId} were not kept" }
        val draftPayload = if (payload.size > limits.editLimitBytes) {
            DraftPayload.Original(payload, OriginalReason.ABOVE_EDIT_LIMIT)
        } else {
            val text = strictUtf8(payload.copyBytes())
            when {
                text == null -> DraftPayload.Original(payload, OriginalReason.NOT_UTF8)
                text.isEmpty() || isJson(payload, isActive) -> DraftPayload.Text(text, TextFormat.JSON)
                else -> DraftPayload.Text(text, TextFormat.TEXT)
            }
        }
        val p = r.properties
        val props = if (p == null) {
            DraftProperties()
        } else {
            val correlation = p.correlationData?.copyBytes()
            val correlationText = correlation?.let(::strictUtf8)
            DraftProperties(
                userProperties = p.userProperties,
                contentType = p.contentType.orEmpty(),
                payloadFormat = when (p.payloadFormat) {
                    null -> PayloadFormatChoice.OMITTED
                    PayloadFormat.UNSPECIFIED -> PayloadFormatChoice.UNSPECIFIED
                    PayloadFormat.UTF_8 -> PayloadFormatChoice.UTF_8
                },
                expiryEnabled = p.messageExpirySeconds != null,
                expiryText = p.messageExpirySeconds?.toString().orEmpty(),
                expiryCopiedFromReceived = p.messageExpirySeconds != null,
                responseTopic = p.responseTopic.orEmpty(),
                correlationText = when {
                    correlation == null -> ""
                    correlationText != null -> correlationText
                    else -> Base64.getEncoder().encodeToString(correlation)
                },
                correlationEncoding = if (correlation != null &&
                    correlationText == null
                ) {
                    CorrelationEncoding.BASE64
                } else {
                    CorrelationEncoding.UTF8
                },
            )
        }
        return PublisherDraft(revisions.incrementAndGet(), profileId, r.topic, draftPayload, r.qos, false, props)
    }

    private fun isJson(payload: Payload, isActive: () -> Boolean): Boolean {
        val r = JsonValidation.validate(payload, isActive)
        if (r == JsonValidationResult.Cancelled) throw CancellationException("copy superseded")
        return r.isJsonLike
    }

    /** Zero bytes, retain on, QoS 1, no properties; preparing it sends nothing. */
    fun retainedClear(topic: String, profileId: String) = PublisherDraft(
        revisions.incrementAndGet(),
        profileId,
        topic,
        DraftPayload.Text("", TextFormat.JSON),
        Qos.AT_LEAST_ONCE,
        true,
        DraftProperties(),
    )
}
