package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals

class JsonFoldsTest {
    private class Doc(json: String, wrap: Int = 100) {
        private val recorder = JsonBlocks.Recorder()
        private val src = (
            JsonStreamFormatter.format(ByteArraySource(json.encodeToByteArray()), 1_000_000, recorder) { true } as FormatResult.Formatted
            ).output
        val blocks = recorder.build()!!
        val index = RowIndex.build(src, wrap) { true }!!

        fun rows(folds: JsonFolds) = FoldedRows.of(blocks, index, folds)

        /** Visible rows as trimmed text; a folded one ends in "…". */
        fun visible(folds: JsonFolds): List<String> = rows(folds).let { r ->
            (0 until r.rowCount).map { v ->
                val row = r.rowAt(v)
                assertEquals(v, r.visibleOf(row))
                index.rowText(src, row).trim() + if (r.foldAt(row) >= 0) "…" else ""
            }
        }

        fun block(text: String) = (0 until blocks.count).first { index.rowText(src, blocks.firstLine(it)).trim() == text }
    }

    private val doc = Doc("""{"a":[{"x":1},{"x":2}],"b":{"y":[3]},"c":4}""")

    @Test
    fun `without folds every row is visible`() {
        val rows = doc.rows(JsonFolds())
        assertEquals(doc.index.rowCount, rows.rowCount)
        assertEquals(false, rows.anyFolded)
        assertEquals((0 until doc.index.rowCount).toList(), (0 until rows.rowCount).map(rows::rowAt))
    }

    @Test
    fun `a folded block is its first row, and hidden rows map to it`() {
        val a = doc.block("\"a\": [")
        val folds = JsonFolds().set(doc.blocks, a, folded = true, inside = false)
        assertEquals(listOf("{", "\"a\": […", "\"b\": {", "\"y\": [", "3", "]", "},", "\"c\": 4", "}"), doc.visible(folds))
        assertEquals(1, doc.rows(folds).visibleOf(3))
        assertEquals(doc.visible(JsonFolds()), doc.visible(folds.set(doc.blocks, a, folded = false, inside = false)))
    }

    @Test
    fun `an inner fold is still there after its parent was folded and opened`() {
        val inner = doc.block("\"y\": [")
        val outer = doc.block("\"b\": {")
        val one = JsonFolds().set(doc.blocks, inner, folded = true, inside = false)
        val both = one.set(doc.blocks, outer, folded = true, inside = false)
        assertEquals(1, doc.visible(both).count { it.endsWith("…") })
        assertEquals(doc.visible(one), doc.visible(both.set(doc.blocks, outer, folded = false, inside = false)))
    }

    @Test
    fun `with everything inside, opening the block shows its inner blocks folded`() {
        val a = doc.block("\"a\": [")
        val folds = JsonFolds().set(doc.blocks, a, folded = true, inside = true).set(doc.blocks, a, folded = false, inside = false)
        assertEquals(listOf("{", "\"a\": [", "{…", "{…", "],"), doc.visible(folds).take(5))
        val open = folds.set(doc.blocks, a, folded = false, inside = true)
        assertEquals(doc.visible(JsonFolds()), doc.visible(open))
    }

    @Test
    fun `Collapse all keeps the top level visible`() {
        assertEquals(listOf("{", "\"a\": […", "\"b\": {…", "\"c\": 4", "}"), doc.visible(JsonFolds.COLLAPSED))
    }

    @Test
    fun `folds apply to the next message by place, and new items follow Collapse all`() {
        val a = doc.block("\"a\": [")
        val opened = JsonFolds.COLLAPSED.set(doc.blocks, a, folded = false, inside = false)
        val next = Doc("""{"first":0,"a":[{"x":1},{"x":2},{"x":3}],"n":[1]}""")
        assertEquals(listOf("{", "\"first\": 0,", "\"a\": [", "{…", "{…", "{…", "],", "\"n\": […", "}"), next.visible(opened))
    }

    @Test
    fun `a key that wraps over rows keeps all its rows and folds the rest`() {
        val wrapped = Doc("""{"${"k".repeat(25)}":[1,2],"z":3}""", wrap = 10)
        val folds = JsonFolds.COLLAPSED
        val rows = wrapped.rows(folds)
        val text = wrapped.visible(folds)
        assertEquals("\"z\": 3", text[text.size - 2])
        assertEquals(1, text.count { it.endsWith("[…") })
        assertEquals(wrapped.index.rowCount - 3, rows.rowCount)
    }

    @Test
    fun `the whole document can be folded`() {
        assertEquals(listOf("{…"), doc.visible(JsonFolds().set(doc.blocks, 0, folded = true, inside = false)))
    }
}
