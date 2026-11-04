package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** One-line preview of a topic's own latest payload (§5 exact-topic rule), bounded in bytes decoded and chars kept. */
sealed interface PreviewText {
    data object None : PreviewText
    data object Empty : PreviewText
    data class Text(val text: String) : PreviewText
    data class Large(val sizeLabel: String, val text: String) : PreviewText
    data object NotRetained : PreviewText

    companion object {
        fun of(record: MessageRecord?, limits: RuntimeLimits): PreviewText {
            if (record == null) return None
            val payload = record.payload ?: return if (record.payloadSize == 0) Empty else NotRetained
            if (payload.size == 0) return Empty
            val n = minOf(payload.size, limits.previewBytes)
            val text = decode(payload.copyRange(0, n), truncated = n < payload.size, maxChars = limits.previewChars)
            return if (payload.size > limits.editLimitBytes) Large(sizeLabel(payload.size.toLong()), text) else Text(text)
        }

        fun sizeLabel(bytes: Long): String = when {
            bytes < 1_000 -> "$bytes B"
            bytes < 1_000_000 -> String.format(Locale.US, "%.1f kB", bytes / 1e3)
            bytes < 1_000_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
            else -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
        }

        private fun decode(bytes: ByteArray, truncated: Boolean, maxChars: Int): String {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val out = CharBuffer.allocate(bytes.size)
            // When the byte window was cut, a sequence split at its end is left undecoded instead of becoming U+FFFD.
            decoder.decode(ByteBuffer.wrap(bytes), out, !truncated)
            if (!truncated) decoder.flush(out)
            out.flip()
            val sb = StringBuilder(minOf(out.length, maxChars))
            var pendingSpace = false
            while (out.hasRemaining()) {
                val c = out.get()
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    pendingSpace = sb.isNotEmpty()
                    continue
                }
                val need = (if (pendingSpace) 1 else 0) + (if (Character.isHighSurrogate(c)) 2 else 1)
                if (sb.length + need > maxChars) break
                if (pendingSpace) sb.append(' ')
                pendingSpace = false
                sb.append(c)
            }
            return sb.toString()
        }
    }
}
