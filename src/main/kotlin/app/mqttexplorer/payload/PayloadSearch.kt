package app.mqttexplorer.payload

import app.mqttexplorer.core.ByteSource

/** One entry per match, in byte order; [total] stops at the match cap, with [truncated] set when more exist. */
class SearchResult(val matchRows: IntArray, val total: Int, val truncated: Boolean) {
    override fun equals(other: Any?) =
        other is SearchResult && matchRows.contentEquals(other.matchRows) && total == other.total && truncated == other.truncated

    override fun hashCode() = 31 * (31 * matchRows.contentHashCode() + total) + truncated.hashCode()

    override fun toString() = "SearchResult(total=$total, truncated=$truncated)"
}

/** Byte-level find (spec §5): ASCII letters fold case, every other byte must match exactly; matches do not overlap. */
object PayloadSearch {
    private const val CHECK_EVERY = 64 * 1024

    fun find(src: ByteSource, index: RowIndex, query: String, maxMatches: Int = 10_000, isActive: () -> Boolean): SearchResult? {
        val needle = query.encodeToByteArray().also { for (i in it.indices) it[i] = fold(it[i]) }
        if (needle.isEmpty()) return SearchResult(IntArray(0), 0, false)
        val rows = ArrayList<Int>()
        val first = needle[0]
        val last = src.size - needle.size
        var i = 0
        var nextCheck = 0
        while (i <= last) {
            if (i >= nextCheck) {
                if (!isActive()) return null
                nextCheck = i + CHECK_EVERY
            }
            if (fold(src.byteAt(i)) == first && matchesAt(src, i, needle)) {
                if (rows.size == maxMatches) return SearchResult(rows.toIntArray(), rows.size, true)
                rows += rowOf(index, i)
                i += needle.size
            } else {
                i++
            }
        }
        return SearchResult(rows.toIntArray(), rows.size, false)
    }

    private fun matchesAt(src: ByteSource, at: Int, needle: ByteArray): Boolean {
        for (k in 1 until needle.size) if (fold(src.byteAt(at + k)) != needle[k]) return false
        return true
    }

    private fun fold(b: Byte): Byte = if (b in 'A'.code.toByte()..'Z'.code.toByte()) (b + 32).toByte() else b

    private fun rowOf(index: RowIndex, offset: Int): Int {
        val i = index.rowStarts.binarySearch(offset)
        return if (i >= 0) i else -i - 2
    }
}
