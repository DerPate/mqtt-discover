package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class JsonBlocksTest {
    private class Doc(val text: String, val blocks: JsonBlocks?) {
        val lines = text.lines()

        /** Each block as "first-last size", with 1-based lines like the gutter. */
        fun summary() = blocks!!.let { b ->
            (0 until b.count).map {
                "${b.firstLine(it) + 1}-${b.lastLine(it) + 1} ${b.size(it)}${if (b.isArray(it)) " items" else " keys"}"
            }
        }
    }

    private fun format(json: String, maxBlocks: Int = JsonBlocks.MAX_BLOCKS): Doc {
        val recorder = JsonBlocks.Recorder(maxBlocks)
        val r = assertIs<FormatResult.Formatted>(
            JsonStreamFormatter.format(ByteArraySource(json.encodeToByteArray()), 1_000_000, recorder) { true },
        )
        return Doc(r.output.copyRange(0, r.output.size).decodeToString(), recorder.build())
    }

    @Test
    fun `blocks have the lines and sizes of the formatted text`() {
        val doc = format("""{"a":[1,{"b":2,"c":[[3],4]}],"d":{"e":null}}""")
        assertEquals(listOf("1-17 2 keys", "2-13 2 items", "4-12 2 keys", "6-11 2 items", "7-9 1 items", "14-16 1 keys"), doc.summary())
        for (i in 0 until doc.blocks!!.count) {
            val (open, close) = if (doc.blocks.isArray(i)) '[' to ']' else '{' to '}'
            assertEquals(open, doc.lines[doc.blocks.firstLine(i)].last())
            assertEquals(close, doc.lines[doc.blocks.lastLine(i)].trim().first())
        }
    }

    @Test
    fun `empty containers and scalars are no blocks`() {
        assertEquals(listOf("1-5 3 keys"), format("""{"a":[],"b":{},"c":1}""").summary())
        assertNull(format("[]").blocks)
        assertNull(format("42").blocks)
    }

    @Test
    fun `brackets and quotes inside strings open nothing`() {
        assertEquals(listOf("1-4 2 keys"), format("""{"a{[\"":"[{\\\"","b":"}\n]"}""").summary())
    }

    @Test
    fun `an id is the place in the JSON, whatever the values and the order of keys`() {
        fun ids(json: String) = format(json).blocks!!.let { b -> (0 until b.count).map(b::id) }
        // In document order: the root, a, a[0], a[1], z.
        val first = ids("""{"a":[{"x":1},{"x":2}],"z":[1]}""")
        val other = ids("""{"new":true,"z":[5,6],"a":[{"y":[]},{"x":0},{"x":3}]}""")
        assertEquals(listOf(first[4], first[1], first[2], first[3]), other.subList(1, 5))
        assertEquals(6, (other + first).toSet().size)
        // "Aa" and "BB" have the same String.hashCode.
        val clash = ids("""{"Aa":[1],"BB":[1]}""")
        assertNotEquals(clash[1], clash[2])
    }

    @Test
    fun `the blocks around a line are found from the outside in`() {
        val b = format("""{"a":[1,{"b":2}],"c":[3]}""").blocks!!
        // Line 5 (index 4) is "b": 2 inside $, a and a[1].
        assertEquals(listOf(0, 1, 2), b.enclosing(4))
        assertEquals(listOf(0), b.enclosing(1))
        assertEquals(emptyList(), b.enclosing(0))
        assertEquals(1, b.blockAtLine(1))
        assertEquals(-1, b.blockAtLine(2))
    }

    @Test
    fun `too many blocks give none instead of some`() {
        assertEquals(3, format("[[1],[2]]", maxBlocks = 3).blocks!!.count)
        assertNull(format("[[1],[2],[3]]", maxBlocks = 3).blocks)
    }
}
