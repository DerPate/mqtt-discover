package app.mqttdiscover.core

import java.nio.ByteBuffer
import java.nio.CharBuffer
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
 * Whether the whole source is well-formed UTF-8, read in 8 KiB slices so a 25 MB payload is never copied or decoded
 * into one string. A sequence split across slices is carried over; one cut off at the end is malformed.
 */
fun ByteSource.isValidUtf8(): Boolean {
    val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    // A carried-over partial sequence is at most three bytes, and UTF-8 never decodes to more chars than bytes.
    val input = ByteBuffer.allocate(UTF8_CHUNK + BMP_BYTES).flip()
    val output = CharBuffer.allocate(UTF8_CHUNK + BMP_BYTES)
    var read = 0
    while (true) {
        input.compact()
        val n = minOf(UTF8_CHUNK, size - read)
        if (n > 0) input.put(copyRange(read, read + n))
        read += n
        input.flip()
        val end = read == size
        if (decoder.decode(input, output, end).isError) return false
        output.clear()
        if (end) return decoder.flush(output).isUnderflow && !input.hasRemaining()
    }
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
private const val UTF8_CHUNK = 8192
