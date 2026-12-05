package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import java.util.Base64
import java.util.HexFormat

/**
 * Hex or Base64 rows of [source], encoded one visible row at a time (design §3.5): a Hex row covers 16 bytes as
 * spaced pairs, a Base64 row 48 bytes as 64 characters (the final row padded). Nothing the size of the payload is
 * ever materialized, so a 25 MB message costs no more than its largest visible rows.
 */
class EncodedPayloadRows(private val source: ByteSource, val encoding: PayloadEncoding) {
    init {
        require(encoding.binary) { "only Hex and Base64 are shown as byte rows" }
    }

    private val width = if (encoding == PayloadEncoding.HEX) HEX_BYTES else BASE64_BYTES

    val rowCount: Int = ((source.size.toLong() + width - 1) / width).toInt()

    /** Offset of the row's first byte in the original payload; the gutter shows it. */
    fun rowStart(index: Int): Int = index * width

    fun rowText(index: Int): String {
        val from = rowStart(index)
        val bytes = source.copyRange(from, minOf(source.size, from + width))
        return if (encoding == PayloadEncoding.HEX) SPACED_HEX.formatHex(bytes) else Base64.getEncoder().encodeToString(bytes)
    }

    private companion object {
        const val HEX_BYTES = 16
        const val BASE64_BYTES = 48
        val SPACED_HEX: HexFormat = HexFormat.ofDelimiter(" ")
    }
}
