package app.mqttdiscover.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Decodes [bytes] only if they are well-formed UTF-8, so re-encoding gives the same bytes back. */
fun strictUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

/**
 * Whether [s] encodes to more than [limit] UTF-8 bytes. Counts without encoding and stops at the limit, so rejecting a
 * huge paste costs no copy of it. An unpaired surrogate counts as three bytes (conservative).
 */
fun utf8LengthExceeds(s: CharSequence, limit: Int): Boolean {
    var bytes = 0L
    var i = 0
    while (i < s.length) {
        val c = s[i]
        bytes += when {
            c.code < ONE_BYTE_LIMIT -> 1

            c.code < TWO_BYTE_LIMIT -> 2

            c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                i++
                SURROGATE_PAIR_BYTES
            }

            else -> BMP_BYTES
        }
        if (bytes > limit) return true
        i++
    }
    return false
}

private const val ONE_BYTE_LIMIT = 0x80
private const val TWO_BYTE_LIMIT = 0x800
private const val BMP_BYTES = 3
private const val SURROGATE_PAIR_BYTES = 4
