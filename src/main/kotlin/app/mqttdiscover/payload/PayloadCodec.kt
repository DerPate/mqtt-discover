package app.mqttdiscover.payload

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.grouped
import app.mqttdiscover.core.strictUtf8
import app.mqttdiscover.core.utf8LengthExceeds
import java.nio.charset.CharacterCodingException
import java.util.Base64
import java.util.HexFormat

enum class PayloadEncoding(val label: String) {
    JSON("JSON"),
    TEXT("Text"),
    HEX("Hex"),
    BASE64("Base64"),
    ;

    val binary: Boolean get() = this == HEX || this == BASE64
}

sealed interface DecodeResult {
    data class Valid(val payload: Payload) : DecodeResult
    data class Invalid(val error: String) : DecodeResult
}

sealed interface EncodeResult {
    data class Valid(val text: String) : EncodeResult
    data class Invalid(val error: String) : EncodeResult
}

/** Lossless editor representations, bounded by decoded bytes and a separate allowance for ASCII whitespace (§3.5). */
object PayloadCodec {
    private const val WHITESPACE_LIMIT = 16_384
    private const val BASE64_GROUP = 4
    private const val BASE64_BYTES = 3
    private const val HEX_ERROR = "Enter complete pairs of hexadecimal digits."
    private const val BASE64_ERROR = "Enter standard Base64 with valid padding."

    fun exceedsEditorBounds(text: String, encoding: PayloadEncoding, maxBytes: Int): Boolean {
        if (!encoding.binary) return utf8LengthExceeds(text, maxBytes)
        val compactLimit = if (encoding == PayloadEncoding.HEX) 2L * maxBytes else BASE64_GROUP * ((maxBytes + 2L) / BASE64_BYTES)
        if (text.length > compactLimit + WHITESPACE_LIMIT) return true
        val spaces = text.count(::isWhitespace)
        return spaces > WHITESPACE_LIMIT || text.length - spaces > compactLimit
    }

    fun decode(text: String, encoding: PayloadEncoding, maxBytes: Int): DecodeResult {
        require(maxBytes >= 0)
        if (exceedsEditorBounds(text, encoding, maxBytes)) return limitError(maxBytes)
        return when (encoding) {
            PayloadEncoding.HEX -> decodeHex(text)

            PayloadEncoding.BASE64 -> decodeBase64(text.filterNot(::isWhitespace), maxBytes)

            PayloadEncoding.TEXT, PayloadEncoding.JSON -> try {
                DecodeResult.Valid(Payload.takeOwnership(text.encodeToByteArray(throwOnInvalidSequence = true)))
            } catch (_: CharacterCodingException) {
                DecodeResult.Invalid("The text contains an incomplete Unicode character.")
            }
        }
    }

    fun encode(payload: Payload, encoding: PayloadEncoding): EncodeResult = when (encoding) {
        PayloadEncoding.HEX -> EncodeResult.Valid(compactHex(payload))

        PayloadEncoding.BASE64 -> EncodeResult.Valid(Base64.getEncoder().encodeToString(payload.copyBytes()))

        PayloadEncoding.JSON, PayloadEncoding.TEXT -> strictUtf8(payload.copyBytes())?.let(EncodeResult::Valid)
            ?: EncodeResult.Invalid("These bytes are not valid UTF-8. Choose Hex or Base64.")
    }

    internal fun compactHex(payload: Payload): String = HexFormat.of().formatHex(payload.copyBytes())

    private fun isWhitespace(c: Char) = c == ' ' || c in '\t'..'\r'

    private fun decodeHex(text: String): DecodeResult {
        val compact = StringBuilder(text.length)
        for (c in text) {
            if (isWhitespace(c)) {
                if (compact.length % 2 != 0) return DecodeResult.Invalid(HEX_ERROR)
            } else {
                compact.append(c)
            }
        }
        return try {
            DecodeResult.Valid(Payload.takeOwnership(HexFormat.of().parseHex(compact)))
        } catch (_: IllegalArgumentException) {
            DecodeResult.Invalid(HEX_ERROR)
        }
    }

    private fun decodeBase64(compact: String, maxBytes: Int): DecodeResult {
        if (compact.length % BASE64_GROUP != 0) return DecodeResult.Invalid(BASE64_ERROR)
        val padding = when {
            compact.endsWith("==") -> 2
            compact.endsWith('=') -> 1
            else -> 0
        }
        if (compact.length.toLong() / BASE64_GROUP * BASE64_BYTES - padding > maxBytes) return limitError(maxBytes)
        return try {
            val bytes = Base64.getDecoder().decode(compact)
            // Java's decoder ignores unused bits in the last sextet. Require the canonical padded spelling.
            if (padding > 0 && Base64.getEncoder().encodeToString(bytes) != compact) {
                DecodeResult.Invalid(BASE64_ERROR)
            } else {
                DecodeResult.Valid(Payload.takeOwnership(bytes))
            }
        } catch (_: IllegalArgumentException) {
            DecodeResult.Invalid(BASE64_ERROR)
        }
    }

    private fun limitError(maxBytes: Int) = DecodeResult.Invalid("Editable payloads are limited to ${maxBytes.grouped()} decoded bytes.")
}
