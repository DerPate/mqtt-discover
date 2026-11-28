package app.mqttdiscover.compare

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.grouped
import app.mqttdiscover.runtime.PreviewText
import com.github.difflib.DiffUtils
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Line diff of two payloads with input and output budgets (design §5.3). java-diff-utils can't be interrupted, so the
 * input budgets bound its runtime and [isActive] is checked before and after the diff.
 */
object TextDiff {
    private const val ROW_OVERHEAD_BYTES = 48

    fun compare(left: ByteSource, right: ByteSource, limits: DiffLimits = DiffLimits(), isActive: () -> Boolean): DiffResult {
        if (!isActive()) return DiffResult.Cancelled
        val l = split(left, limits).getOrElse { return DiffResult.Declined(it.message!!) }
        val r = split(right, limits).getOrElse { return DiffResult.Declined(it.message!!) }
        if (!isActive()) return DiffResult.Cancelled
        val deltas = DiffUtils.diff(l, r).deltas
        if (!isActive()) return DiffResult.Cancelled
        return RowBuilder(l, r, limits).build(
            deltas.map {
                Change(it.source.position, it.source.size(), it.target.position, it.target.size())
            },
        )
    }

    private class Declined(reason: String) : Exception(reason, null, false, false)

    private fun split(src: ByteSource, limits: DiffLimits): Result<List<String>> {
        if (src.size > limits.maxBytesPerSide) {
            return Result.failure(Declined("each side is limited to ${PreviewText.sizeLabel(limits.maxBytesPerSide.toLong())}"))
        }
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(src.copyRange(0, src.size)))
                .toString()
        } catch (_: CharacterCodingException) {
            return Result.failure(Declined("the payload is not UTF-8 text"))
        }
        val lines = text.split('\n')
        if (lines.size > limits.maxLinesPerSide) {
            return Result.failure(Declined("each side is limited to ${limits.maxLinesPerSide.grouped()} lines"))
        }
        if (lines.any { it.length > limits.maxLineLength }) {
            return Result.failure(Declined("a single line is longer than ${limits.maxLineLength.grouped()} characters"))
        }
        return Result.success(lines.map { it.removeSuffix("\r") })
    }

    private data class Change(val leftAt: Int, val leftCount: Int, val rightAt: Int, val rightCount: Int)

    private class RowBuilder(private val left: List<String>, private val right: List<String>, private val limits: DiffLimits) {
        private val rows = ArrayList<DiffRow>()
        private var bytes = 0L

        /** Thrown by [add] when an output budget is reached; [build] turns it into a truncated result. */
        private class Full : RuntimeException(null, null, false, false)

        fun build(changes: List<Change>): DiffResult.Rows {
            val changed = changes.sumOf { maxOf(it.leftCount, it.rightCount) }
            val truncated = try {
                if (changes.isEmpty()) {
                    if (left.isNotEmpty()) add(DiffRow(DiffKind.GAP, null, null, "", gapLines = left.size))
                } else {
                    emit(changes)
                }
                false
            } catch (_: Full) {
                true
            }
            return DiffResult.Rows(rows.toList(), changed, changes.isEmpty(), truncated, bytes)
        }

        private fun emit(changes: List<Change>) {
            var l = 0
            var r = 0
            for ((i, c) in changes.withIndex()) {
                unchanged(l, r, c.leftAt - l, leading = i == 0, trailing = false)
                for (k in 0 until c.leftCount) add(DiffRow(DiffKind.REMOVED, c.leftAt + k + 1, null, left[c.leftAt + k]))
                for (k in 0 until c.rightCount) add(DiffRow(DiffKind.ADDED, null, c.rightAt + k + 1, right[c.rightAt + k]))
                l = c.leftAt + c.leftCount
                r = c.rightAt + c.rightCount
            }
            unchanged(l, r, left.size - l, leading = false, trailing = true)
        }

        /** Emits an unchanged run, keeping [DiffLimits.context] lines next to each change and collapsing the rest. */
        private fun unchanged(l: Int, r: Int, count: Int, leading: Boolean, trailing: Boolean) {
            if (count <= 0) return
            val head = if (leading) 0 else minOf(limits.context, count)
            val tail = if (trailing) 0 else minOf(limits.context, count - head)
            val hidden = count - head - tail
            for (k in 0 until head) add(DiffRow(DiffKind.SAME, l + k + 1, r + k + 1, left[l + k]))
            if (hidden > 0) add(DiffRow(DiffKind.GAP, null, null, "", gapLines = hidden))
            for (k in count - tail until count) add(DiffRow(DiffKind.SAME, l + k + 1, r + k + 1, left[l + k]))
        }

        private fun add(row: DiffRow) {
            val size = 2L * row.text.length + ROW_OVERHEAD_BYTES
            if (rows.size >= limits.maxOutputRows || bytes + size > limits.maxOutputBytes) throw Full()
            rows += row
            bytes += size
        }
    }
}
