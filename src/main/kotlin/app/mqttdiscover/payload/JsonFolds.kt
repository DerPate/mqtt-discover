package app.mqttdiscover.payload

/**
 * What the user folded (D49), by block id, so it applies to the topic's next message too. A rule says whether its block is
 * folded and, with `inside`, what the blocks within it do unless they have their own rule.
 */
data class JsonFolds(private val rules: Map<Long, Rule> = emptyMap()) {
    data class Rule(val folded: Boolean, val inside: Boolean?)

    internal fun rule(id: Long): Rule? = rules[id]

    /** Folds or opens [block] of [blocks]; [inside] includes everything within it. */
    fun set(blocks: JsonBlocks, block: Int, folded: Boolean, inside: Boolean): JsonFolds {
        val id = blocks.id(block)
        if (!inside) return JsonFolds(rules + (id to Rule(folded, rules[id]?.inside)))
        val next = HashMap(rules)
        if (next.isNotEmpty()) for (b in block + 1 until blocks.firstAfter(blocks.lastLine(block))) next.remove(blocks.id(b))
        next[id] = Rule(folded, folded)
        return JsonFolds(next)
    }

    /** Opens the blocks around [line], so it is visible. */
    fun reveal(blocks: JsonBlocks, line: Int): JsonFolds =
        blocks.enclosing(line).fold(this) { folds, b -> folds.set(blocks, b, folded = false, inside = false) }

    companion object {
        /** Collapse all: the top level stays visible. */
        val COLLAPSED = JsonFolds(mapOf(JsonBlocks.ROOT_ID to Rule(folded = false, inside = true)))
    }
}

/**
 * The rows left visible by [JsonFolds]. A folded block keeps the rows of its opening line; the rows after them, through
 * its closing line, are hidden. Only the visible folds are stored, so an open text costs nothing.
 */
class FoldedRows private constructor(
    private val blocks: IntArray,
    /** Last row of each fold's opening line, in text rows and in visible rows. */
    private val openRows: IntArray,
    private val visibleRows: IntArray,
    /** First row after each fold. */
    private val nextRows: IntArray,
    val rowCount: Int,
    /** Longest opening line of a fold, in bytes; its size label comes on top. */
    val widestFold: Int,
) {
    val anyFolded: Boolean get() = blocks.isNotEmpty()

    /** The text row shown at [visible]. */
    fun rowAt(visible: Int): Int {
        val k = lastBefore(visibleRows, visible)
        return if (k < 0) visible else nextRows[k] + visible - visibleRows[k] - 1
    }

    /** Where text row [row] is shown; a hidden row is shown by its fold. */
    fun visibleOf(row: Int): Int {
        val k = lastBefore(openRows, row)
        return when {
            k < 0 -> row
            row < nextRows[k] -> visibleRows[k]
            else -> visibleRows[k] + 1 + row - nextRows[k]
        }
    }

    /** The folded block whose opening line ends in text row [row], or -1. */
    fun foldAt(row: Int): Int = openRows.binarySearch(row).let { if (it >= 0) blocks[it] else -1 }

    companion object {
        fun of(blocks: JsonBlocks, index: RowIndex, folds: JsonFolds): FoldedRows {
            val folded = if (folds == JsonFolds()) IntArray(0) else visibleFolds(blocks, folds)
            val open = IntArray(folded.size)
            val visible = IntArray(folded.size)
            val next = IntArray(folded.size)
            var hidden = 0
            var widest = 0
            for ((k, b) in folded.withIndex()) {
                open[k] = index.firstRowOfLine(blocks.firstLine(b) + 1) - 1
                next[k] = index.firstRowOfLine(blocks.lastLine(b) + 1)
                visible[k] = open[k] - hidden
                hidden += next[k] - open[k] - 1
                widest = maxOf(widest, index.rowStarts[open[k] + 1] - index.rowStarts[open[k]])
            }
            return FoldedRows(folded, open, visible, next, index.rowCount - hidden, widest)
        }

        /** The folded blocks that are not inside another folded one, in document order. */
        private fun visibleFolds(blocks: JsonBlocks, folds: JsonFolds): IntArray {
            val folded = ArrayList<Int>()
            // Blocks whose rule covers what is within them; the innermost is last.
            val covering = ArrayDeque<Pair<Int, Boolean>>()
            var b = 0
            while (b < blocks.count) {
                while (covering.isNotEmpty() && blocks.lastLine(covering.last().first) < blocks.firstLine(b)) covering.removeLast()
                val rule = folds.rule(blocks.id(b))
                rule?.inside?.let { covering.addLast(b to it) }
                if (rule?.folded ?: covering.lastOrNull()?.second ?: false) {
                    folded += b
                    b = blocks.firstAfter(blocks.lastLine(b))
                } else {
                    b++
                }
            }
            return folded.toIntArray()
        }

        /** Index of the last value below [value], or -1. */
        private fun lastBefore(sorted: IntArray, value: Int): Int = sorted.binarySearch(value).let { if (it >= 0) it - 1 else -it - 2 }
    }
}
