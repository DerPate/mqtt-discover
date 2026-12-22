package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.grouped

/**
 * Room for payload rows (D50): [paneColumns] characters fit in the pane including the line numbers, and a row never gets
 * fewer than [minColumns].
 */
data class RowWrap(val paneColumns: Int, val minColumns: Int) {
    /** Characters per row for [src]. Counts from the text alone, so the result can't depend on an earlier wrap. */
    fun columnsFor(src: ByteSource): Int {
        val lines = lineCount(src)
        val single = lines == 1 && src.size > paneColumns - MIN_GUTTER_CHARS
        val digits = (if (single) src.size else lines).grouped().length
        return maxOf(minColumns, paneColumns - maxOf(MIN_GUTTER_CHARS, digits))
    }

    private fun lineCount(src: ByteSource): Int {
        var lines = 1
        // A line break at the very end starts no new line.
        for (i in 0 until src.size - 1) if (src.byteAt(i) == LF) lines++
        return lines
    }

    companion object {
        /** Line numbers never get less room than this (D44). */
        const val MIN_GUTTER_CHARS = 3
        private const val LF = '\n'.code.toByte()
    }
}
