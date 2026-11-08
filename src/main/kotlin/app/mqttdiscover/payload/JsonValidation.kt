package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.exc.StreamConstraintsException

sealed interface JsonValidationResult {
    data object Valid : JsonValidationResult
    data class Invalid(val message: String, val byteOffset: Long) : JsonValidationResult

    /** Well-formed as far as read, but beyond a parser limit; same meaning as [FormatResult.Unsupported]. */
    data class Unsupported(val limit: FormatLimit) : JsonValidationResult
    data object Cancelled : JsonValidationResult
}

/**
 * Token-only check that [src] holds exactly one complete JSON value, under the formatter's parser constraints. Nothing
 * is written, so memory stays bounded by the parser's own buffers whatever the input expands to when pretty-printed.
 */
object JsonValidation {
    private const val CHECK_EVERY_TOKENS = 4_096

    val JsonValidationResult.isJsonLike: Boolean get() = this == JsonValidationResult.Valid || this is JsonValidationResult.Unsupported

    fun validate(src: ByteSource, isActive: () -> Boolean): JsonValidationResult = try {
        JsonStreamFormatter.createParser(src).use { p -> walk(p, src.size.toLong(), isActive) }
    } catch (e: StreamConstraintsException) {
        JsonValidationResult.Unsupported(JsonStreamFormatter.limitOf(e))
    } catch (e: JsonProcessingException) {
        JsonValidationResult.Invalid(e.originalMessage, e.location?.byteOffset?.coerceAtLeast(0) ?: 0)
    }

    /** Reads one root value; `null` from [step] means "keep going". */
    private fun walk(p: JsonParser, size: Long, isActive: () -> Boolean): JsonValidationResult {
        var depth = 0
        var tokens = 0
        var outcome: JsonValidationResult? = null
        while (outcome == null) {
            val token = p.nextToken()
            outcome = when {
                token == null -> JsonValidationResult.Invalid(
                    if (tokens ==
                        0
                    ) {
                        "No JSON content."
                    } else {
                        "Unexpected end of input."
                    },
                    if (tokens == 0) 0 else size,
                )

                ++tokens % CHECK_EVERY_TOKENS == 0 && !isActive() -> JsonValidationResult.Cancelled

                else -> {
                    if (token.isStructStart) {
                        depth++
                    } else if (token.isStructEnd) {
                        depth--
                    }
                    if (depth == 0) trailing(p) else null
                }
            }
        }
        return outcome
    }

    private fun trailing(p: JsonParser): JsonValidationResult = if (p.nextToken() == null) {
        JsonValidationResult.Valid
    } else {
        JsonValidationResult.Invalid("Unexpected content after the JSON value.", p.currentTokenLocation().byteOffset)
    }
}
