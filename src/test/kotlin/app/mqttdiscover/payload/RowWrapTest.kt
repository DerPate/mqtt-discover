package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals

class RowWrapTest {
    private fun src(s: String) = ByteArraySource(s.encodeToByteArray())

    @Test
    fun `rows get what the line numbers leave of the pane`() {
        assertEquals(197, RowWrap(200, 40).columnsFor(src("a\nb")))
        assertEquals(195, RowWrap(200, 40).columnsFor(src("a\n".repeat(1_000))))
        assertEquals(197, RowWrap(200, 40).columnsFor(src("a\n".repeat(999))))
    }

    @Test
    fun `a single line that wraps leaves room for byte offsets`() {
        assertEquals(197, RowWrap(200, 40).columnsFor(src("x".repeat(197))))
        assertEquals(195, RowWrap(200, 40).columnsFor(src("x".repeat(5_000))))
    }

    @Test
    fun `rows are never shorter than the minimum`() {
        assertEquals(140, RowWrap(100, 140).columnsFor(src("a")))
        assertEquals(40, RowWrap(10, 40).columnsFor(src("a")))
    }

    @Test
    fun `the index knows its widest row and the row of an offset`() {
        val index = RowIndex.build(src("ab\näöüß\n" + "x".repeat(12)), 10) { true }!!
        assertEquals(10, index.wrapColumns)
        assertEquals(10, index.widestRow)
        assertEquals(4, RowIndex.build(src("ab\näöüß\n"), 10) { true }!!.widestRow)
        for (row in 0 until index.rowCount) {
            assertEquals(row, index.rowOf(index.rowStarts[row]))
            assertEquals(row, index.rowOf(index.rowStarts[row] + 1))
        }
    }
}
