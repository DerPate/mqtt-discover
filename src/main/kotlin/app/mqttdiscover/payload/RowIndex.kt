package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import java.util.BitSet

/**
 * Row offsets for the virtualized viewer (spec §5): a row ends after a line break or after `wrapColumns` UTF-8 code
 * points, never inside a code point. Built in one linear pass, so a single 25 MB minified line costs one scan.
 */
class RowIndex private constructor(
    val rowStarts: IntArray,
    val lineOfRow: IntArray,
    val inJsonStringAtRowStart: BitSet,
    val lineCount: Int,
    val wrapColumns: Int,
    /** Characters in the longest row. */
    val widestRow: Int,
) {
    val rowCount: Int get() = rowStarts.size

    /** One wrapped line has only one line number, so its rows show byte offsets. */
    val gutter: GutterMode get() = if (lineCount == 1 && rowCount > 1) GutterMode.BYTE_OFFSETS else GutterMode.LINE_NUMBERS

    /** The row that holds byte [offset]. */
    fun rowOf(offset: Int): Int = rowStarts.binarySearch(offset).let { if (it >= 0) it else maxOf(0, -it - 2) }

    /** The first row of [line], or [rowCount] past the last line. */
    fun firstRowOfLine(line: Int): Int {
        if (line >= lineCount) return rowCount
        // Every line has at least one row, so the row is never before the line's number.
        var low = line
        var high = rowCount - 1
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lineOfRow[mid] < line) low = mid + 1 else high = mid
        }
        return low
    }

    fun rowText(src: ByteSource, row: Int): String {
        val from = rowStarts[row]
        var to = if (row + 1 < rowStarts.size) rowStarts[row + 1] else src.size
        if (to > from && src.byteAt(to - 1) == LF) to--
        if (to > from && src.byteAt(to - 1) == CR) to--
        return String(src.copyRange(from, to), Charsets.UTF_8)
    }

    companion object {
        private const val LF = '\n'.code.toByte()
        private const val CR = '\r'.code.toByte()
        private const val QUOTE = '"'.code.toByte()
        private const val BACKSLASH = '\\'.code.toByte()
        private const val CHECK_EVERY = 64 * 1024

        /** Returns `null` as soon as [isActive] reports cancellation. */
        fun build(src: ByteSource, wrapColumns: Int, isActive: () -> Boolean): RowIndex? {
            val size = src.size
            var starts = IntArray(maxOf(16, size / maxOf(wrapColumns, 1) + 16))
            var lines = IntArray(starts.size)
            val inString = BitSet()
            var rows = 0
            var line = 0
            var codePoints = 0
            var widest = 0
            var stringState = false
            var escaped = false

            fun startRow(at: Int) {
                if (rows == starts.size) {
                    starts = starts.copyOf(rows * 2)
                    lines = lines.copyOf(rows * 2)
                }
                starts[rows] = at
                lines[rows] = line
                if (stringState) inString.set(rows)
                rows++
                codePoints = 0
            }

            if (size == 0) startRow(0)
            var i = 0
            var rowOpen = false
            while (i < size) {
                if (i % CHECK_EVERY == 0 && !isActive()) return null
                val b = src.byteAt(i)
                val isLineBreak = b == LF || (b == CR && i + 1 < size && src.byteAt(i + 1) == LF)
                val isLead = (b.toInt() and 0xC0) != 0x80
                if (!rowOpen) {
                    startRow(i)
                    rowOpen = true
                } else if (isLead && !isLineBreak && codePoints == wrapColumns) {
                    startRow(i)
                }
                if (isLead && !isLineBreak && ++codePoints > widest) widest = codePoints
                if (escaped) {
                    escaped = false
                } else if (b == QUOTE) {
                    stringState = !stringState
                } else if (b == BACKSLASH && stringState) {
                    escaped = true
                }
                if (b == LF) {
                    line++
                    rowOpen = false
                }
                i++
            }
            val lineCount = if (rows == 0) 1 else lines[rows - 1] + 1
            return RowIndex(starts.copyOf(rows), lines.copyOf(rows), inString, lineCount, wrapColumns, widest)
        }
    }
}
