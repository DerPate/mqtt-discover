package app.mqttdiscover.ui.tree

import app.mqttdiscover.core.grouped
import app.mqttdiscover.core.strictUtf8
import app.mqttdiscover.runtime.ScopeEntry

data class LatestCopyResult(val text: String, val copied: Int, val total: Int)

/** Clipboard text for **Copy latest message** (D28): `## <topic>` then the latest payload, per topic in scope. */
object LatestCopy {
    const val CAP_BYTES = 67_108_864

    fun format(entries: List<ScopeEntry>, capBytes: Int = CAP_BYTES): LatestCopyResult {
        val sb = StringBuilder()
        var bytes = 0L
        var copied = 0
        for (e in entries) {
            val payload = e.latest.payload
            val decoded = payload?.let { strictUtf8(it.copyBytes()) }
            val body = when {
                payload == null -> "<payload not retained (memory limit)>"
                decoded == null -> "<binary payload, ${payload.size.grouped()} bytes, not copied>"
                else -> decoded
            }
            // Decoded text re-encodes to exactly the payload's bytes; placeholders are ASCII.
            val bodyBytes = if (decoded != null) payload.size else body.length
            val entryBytes = HEADER.length + e.topic.encodeToByteArray().size + 1 + bodyBytes + 1
            if (bytes + entryBytes > capBytes) break
            sb.append(HEADER).append(e.topic).append('\n').append(body).append('\n')
            bytes += entryBytes
            copied++
        }
        return LatestCopyResult(sb.toString(), copied, entries.size)
    }

    fun notice(r: LatestCopyResult): String = when {
        r.copied < r.total -> "Copied ${r.copied.grouped()} of ${r.total.grouped()} topics; the clipboard limit is 64 MB."
        r.copied == 1 -> "Copied the latest message of 1 topic."
        else -> "Copied latest messages of ${r.copied.grouped()} topics."
    }

    private const val HEADER = "## "
}
