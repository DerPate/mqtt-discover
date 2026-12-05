package app.mqttdiscover.publisher

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.EncodeResult
import app.mqttdiscover.payload.PayloadCodec
import app.mqttdiscover.payload.PayloadEncoding

/**
 * A message the user saved by name for one profile (design §3.6): the original payload bytes, the representation it
 * was edited in, and everything else a draft carries. No connection details, passwords or key material.
 */
data class SavedMessage(
    val id: String,
    val profileId: String,
    val name: String,
    val topic: String,
    val payload: Payload,
    val encoding: PayloadEncoding,
    val qos: Qos,
    val retain: Boolean,
    val properties: DraftProperties,
) {
    override fun toString() = "SavedMessage($id)"

    /** The draft this message loads as; bytes that are not text in [encoding] open as Hex. */
    fun toDraft(base: PublisherDraft, editLimitBytes: Int): PublisherDraft {
        val (text, format) = when (val e = PayloadCodec.encode(payload, encoding)) {
            is EncodeResult.Valid -> e.text to encoding
            is EncodeResult.Invalid -> PayloadCodec.compactHex(payload) to PayloadEncoding.HEX
        }
        return base.copy(
            topic = topic,
            payload = DraftPayload.Text(text, format, editLimitBytes),
            qos = qos,
            retain = retain,
            properties = properties,
        )
    }

    companion object {
        /** The draft's decoded bytes as a message to save, or null when the payload is invalid or view-only. */
        fun fromDraft(d: PublisherDraft, profileId: String, name: String): SavedMessage? {
            val text = d.payload as? DraftPayload.Text ?: return null
            val bytes = (text.decoded as? DecodeResult.Valid)?.payload ?: return null
            return SavedMessage("", profileId, name, d.topic, bytes, text.format, d.qos, d.retain, d.properties)
        }
    }
}

/** Listing data, without the payload, which is read only when a message is loaded. */
data class SavedMessageInfo(val id: String, val profileId: String, val name: String, val topic: String, val bytes: Int, val qos: Qos)

sealed interface SavedIndex {
    data class Loaded(val messages: List<SavedMessageInfo>) : SavedIndex
    data class Unsupported(val version: Int) : SavedIndex
    data class Malformed(val message: String) : SavedIndex
}

/** Shown to the user as is. */
class SavedMessageException(message: String, cause: Throwable? = null) : Exception(message, cause)
