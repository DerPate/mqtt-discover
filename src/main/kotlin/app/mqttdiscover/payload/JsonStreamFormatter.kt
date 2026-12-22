package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.ByteSource
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.json.JsonWriteFeature
import com.fasterxml.jackson.core.util.DefaultIndenter
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter
import com.fasterxml.jackson.core.util.Separators
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

enum class FormatLimit { NESTING, NUMBER, KEY }

sealed interface FormatResult {
    data class Formatted(val output: ByteArraySource) : FormatResult
    data class TooLarge(val size: Int, val budget: Int) : FormatResult
    data class Invalid(val message: String, val byteOffset: Long) : FormatResult

    /** Well-formed as far as read, but beyond a parser limit: not evidence that the payload is invalid. */
    data class Unsupported(val limit: FormatLimit) : FormatResult
    data object Cancelled : FormatResult
}

/**
 * Token-by-token pretty printer (spec §5): no object tree, so duplicate keys and number lexemes survive and memory is
 * bounded by the output buffer. The original bytes are only read.
 */
object JsonStreamFormatter {
    private const val CHECK_EVERY_TOKENS = 4_096

    private val factory: JsonFactory = JsonFactory.builder()
        .streamReadConstraints(
            StreamReadConstraints.builder().maxNestingDepth(1_000).maxNumberLength(10_000).maxStringLength(Int.MAX_VALUE).build(),
        )
        .enable(JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8)
        .build()

    private val indenter = DefaultIndenter("  ", "\n")
    private val printer = DefaultPrettyPrinter()
        .withSeparators(Separators.createDefaultInstance().withObjectFieldValueSpacing(Separators.Spacing.AFTER))
        .apply {
            indentObjectsWith(indenter)
            indentArraysWith(indenter)
        }

    /** [blocks] records where objects and arrays start and end in the output (D49). */
    fun format(src: ByteSource, budgetBytes: Int, blocks: JsonBlocks.Recorder? = null, isActive: () -> Boolean): FormatResult {
        if (src.size > budgetBytes) return FormatResult.TooLarge(src.size, budgetBytes)
        val out = BoundedOutput(budgetBytes)
        try {
            createParser(src).use { p ->
                factory.createGenerator(out).use { g ->
                    g.prettyPrinter = DefaultPrettyPrinter(printer)
                    var token = p.nextToken() ?: return FormatResult.Invalid("No JSON content.", 0)
                    var tokens = 0
                    var depth = 0
                    while (true) {
                        if (++tokens % CHECK_EVERY_TOKENS == 0 && !isActive()) return FormatResult.Cancelled
                        copy(token, p, g)
                        blocks?.token(token, p::currentName)
                        if (token.isStructStart) {
                            depth++
                        } else if (token.isStructEnd) {
                            depth--
                        }
                        if (depth == 0) break
                        token = p.nextToken() ?: return FormatResult.Invalid("Unexpected end of input.", src.size.toLong())
                    }
                    if (p.nextToken() !=
                        null
                    ) {
                        return FormatResult.Invalid("Unexpected content after the JSON value.", p.currentTokenLocation().byteOffset)
                    }
                }
            }
        } catch (_: BoundedOutput.Overflow) {
            return FormatResult.TooLarge(out.written, budgetBytes)
        } catch (e: StreamConstraintsException) {
            return FormatResult.Unsupported(limitOf(e))
        } catch (e: JsonProcessingException) {
            return FormatResult.Invalid(e.originalMessage, e.location?.byteOffset?.coerceAtLeast(0) ?: 0)
        }
        return FormatResult.Formatted(ByteArraySource(out.toByteArray()))
    }

    /** A parser with the shared constraints; [JsonValidation] uses the same one. */
    internal fun createParser(src: ByteSource): JsonParser = factory.createParser(SourceInputStream(src))

    internal fun limitOf(e: StreamConstraintsException): FormatLimit = when {
        e.message.orEmpty().contains("nesting depth", ignoreCase = true) -> FormatLimit.NESTING
        e.message.orEmpty().contains("Number", ignoreCase = false) -> FormatLimit.NUMBER
        else -> FormatLimit.KEY
    }

    private fun copy(t: JsonToken, p: JsonParser, g: JsonGenerator) {
        when (t) {
            JsonToken.START_OBJECT -> g.writeStartObject()
            JsonToken.END_OBJECT -> g.writeEndObject()
            JsonToken.START_ARRAY -> g.writeStartArray()
            JsonToken.END_ARRAY -> g.writeEndArray()
            JsonToken.FIELD_NAME -> g.writeFieldName(p.currentName())
            JsonToken.VALUE_STRING -> g.writeString(p.textCharacters, p.textOffset, p.textLength)
            JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT -> g.writeNumber(p.text)
            JsonToken.VALUE_TRUE -> g.writeBoolean(true)
            JsonToken.VALUE_FALSE -> g.writeBoolean(false)
            JsonToken.VALUE_NULL -> g.writeNull()
            else -> error("unexpected token $t")
        }
    }

    private class SourceInputStream(private val src: ByteSource) : InputStream() {
        private var pos = 0

        override fun read(): Int = if (pos < src.size) src.byteAt(pos++).toInt() and 0xFF else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos >= src.size) return -1
            val n = minOf(len, src.size - pos)
            src.copyRange(pos, pos + n).copyInto(b, off)
            pos += n
            return n
        }
    }

    private class BoundedOutput(private val limit: Int) : OutputStream() {
        class Overflow : RuntimeException(null, null, false, false)

        private val buf = ByteArrayOutputStream()
        var written = 0
            private set

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            written += len
            if (written > limit) throw Overflow()
            buf.write(b, off, len)
        }

        fun toByteArray(): ByteArray = buf.toByteArray()
    }
}
