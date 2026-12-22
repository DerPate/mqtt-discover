package app.mqttdiscover.payload

import com.fasterxml.jackson.core.JsonToken
import java.util.BitSet

/**
 * The non-empty objects and arrays of a formatted JSON text in document order (D49), as recorded by [JsonStreamFormatter]
 * while it writes: line numbers count from 0, and every block opens at the end of its own line. Primitive arrays, because
 * a 16 MB text can hold hundreds of thousands of blocks.
 */
class JsonBlocks private constructor(
    private val firstLines: IntArray,
    private val lastLines: IntArray,
    private val sizes: IntArray,
    private val parents: IntArray,
    private val ids: LongArray,
    private val arrays: BitSet,
) {
    val count: Int get() = firstLines.size

    /** Storage these arrays take, counted with the formatted copy. */
    val bytes: Long get() = count.toLong() * (4 * Int.SIZE_BYTES + Long.SIZE_BYTES) + arrays.size() / Byte.SIZE_BITS

    fun firstLine(block: Int): Int = firstLines[block]

    fun lastLine(block: Int): Int = lastLines[block]

    /** Keys of an object, items of an array. */
    fun size(block: Int): Int = sizes[block]

    fun isArray(block: Int): Boolean = arrays[block]

    /** The block's place in the JSON (keys and indexes from the root) as a hash, so the next message has the same one. */
    fun id(block: Int): Long = ids[block]

    /** The block that opens in [line], or -1. */
    fun blockAtLine(line: Int): Int = firstLines.binarySearch(line).coerceAtLeast(-1)

    /** The first block that opens after [line], or [count]. */
    fun firstAfter(line: Int): Int = firstLines.binarySearch(line + 1).let { if (it >= 0) it else -it - 1 }

    /** The blocks that hide [line] when folded, outermost first. */
    fun enclosing(line: Int): List<Int> {
        val found = ArrayDeque<Int>()
        var b = firstAfter(line - 1) - 1
        while (b >= 0) {
            if (lastLines[b] >= line) found.addFirst(b)
            b = parents[b]
        }
        return found
    }

    /** Follows the formatter token by token; it starts a new line for every key, item and closing bracket. */
    class Recorder(private val maxBlocks: Int = MAX_BLOCKS) {
        private var firstLines = IntArray(INITIAL)
        private var lastLines = IntArray(INITIAL)
        private var sizes = IntArray(INITIAL)
        private var parents = IntArray(INITIAL)
        private var ids = LongArray(INITIAL)
        private val arrays = BitSet()
        private var count = 0
        private var current = -1
        private var line = 0
        private var key = ""
        private var tooMany = false

        fun token(t: JsonToken, currentName: () -> String) {
            if (tooMany) return
            when {
                t == JsonToken.FIELD_NAME -> {
                    key = currentName()
                    child()
                }

                t.isStructEnd -> end()

                else -> {
                    if (current >= 0 && arrays[current]) child()
                    if (t.isStructStart) start(t == JsonToken.START_ARRAY)
                }
            }
        }

        /** Null when there is nothing to fold, or too much. */
        fun build(): JsonBlocks? = if (tooMany || count == 0) {
            null
        } else {
            JsonBlocks(
                firstLines.copyOf(count),
                lastLines.copyOf(count),
                sizes.copyOf(count),
                parents.copyOf(count),
                ids.copyOf(count),
                arrays,
            )
        }

        private fun child() {
            sizes[current]++
            line++
        }

        private fun start(array: Boolean) {
            if (count == maxBlocks) {
                tooMany = true
                return
            }
            if (count == firstLines.size) grow()
            ids[count] = when {
                current < 0 -> ROOT_ID
                arrays[current] -> hash(hash(ids[current], ITEM), sizes[current])
                else -> key.fold(hash(ids[current], KEY)) { h, c -> hash(h, c.code) }
            }
            firstLines[count] = line
            sizes[count] = 0
            parents[count] = current
            arrays[count] = array
            current = count++
        }

        private fun end() {
            val block = current
            current = parents[block]
            if (sizes[block] == 0) {
                // Written as "{ }" in one line: nothing to fold. It has no children, so it is still the last one.
                count--
            } else {
                lastLines[block] = ++line
            }
        }

        private fun grow() {
            val size = count * 2
            firstLines = firstLines.copyOf(size)
            lastLines = lastLines.copyOf(size)
            sizes = sizes.copyOf(size)
            parents = parents.copyOf(size)
            ids = ids.copyOf(size)
        }
    }

    companion object {
        /** About 12 MB of arrays; a JSON with more blocks than this is shown without folding. */
        const val MAX_BLOCKS = 500_000

        const val ROOT_ID = 1L
        private const val INITIAL = 16
        private const val KEY = 1
        private const val ITEM = 2

        /** FNV-1a's prime, over 64 bits: `String.hashCode` would give "Aa" and "BB" the same id. */
        private const val PRIME = 1_099_511_628_211L

        private fun hash(h: Long, value: Int): Long = (h xor value.toLong()) * PRIME
    }
}
