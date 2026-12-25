package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.Payload
import app.mqttdiscover.testing.PerfBudget
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RowIndexTest {
    private fun src(s: String) = ByteArraySource(s.encodeToByteArray())
    private fun build(s: String, wrap: Int = 100) = RowIndex.build(src(s), wrap) { true }!!
    private fun rows(s: String, wrap: Int = 100): List<String> =
        build(s, wrap).let { idx -> (0 until idx.rowCount).map { idx.rowText(src(s), it) } }

    @Test
    fun `wraps a single minified line at 100 code points`() {
        val idx = RowIndex.build(src("x".repeat(250)), 100) { true }!!
        assertEquals(3, idx.rowCount)
        assertEquals(1, idx.lineCount)
        assertEquals(intArrayOf(0, 100, 200).toList(), idx.rowStarts.toList())
        assertEquals(listOf(0, 0, 0), idx.lineOfRow.toList())
    }

    @Test
    fun `never splits a multi-byte code point`() {
        val idx = build("ä".repeat(150))
        assertEquals(listOf(0, 200), idx.rowStarts.toList())
        assertEquals(listOf("ä".repeat(100), "ä".repeat(50)), rows("ä".repeat(150)))
        assertEquals(listOf("🚀".repeat(3), "🚀"), rows("🚀".repeat(4), wrap = 3))
    }

    @Test
    fun `newline and CRLF end rows and lines`() {
        val s = "ab\ncd\r\nef"
        val idx = build(s)
        assertEquals(listOf(0, 3, 7), idx.rowStarts.toList())
        assertEquals(listOf(0, 1, 2), idx.lineOfRow.toList())
        assertEquals(3, idx.lineCount)
        assertEquals(listOf("ab", "cd", "ef"), rows(s))
        // A line of exactly wrap code points followed by its line break does not produce an empty row.
        assertEquals(listOf("abc", "def"), rows("abc\r\ndef", wrap = 3))
        assertEquals(listOf("abc", "d"), rows("abc\nd", wrap = 3))
        assertEquals(listOf("abc", "de", "f"), rows("abcde\nf", wrap = 3))
        assertEquals(listOf(0, 0, 1), build("abcde\nf", wrap = 3).lineOfRow.toList())
        assertEquals(listOf("a", ""), rows("a\n\n"))
    }

    @Test
    fun `a CRLF break is not a code point, so it neither wraps nor widens a row`() {
        val s = "ab\r\ncd"
        val idx = build(s, wrap = 2)
        assertEquals(listOf("ab", "cd"), rows(s, wrap = 2))
        assertEquals(2, idx.widestRow)
    }

    @Test
    fun `a lone CR at the end is content, not a line break`() {
        val idx = build("ab\r")
        assertEquals(1, idx.rowCount)
        assertEquals(1, idx.lineCount)
        assertEquals(3, idx.widestRow)
        assertEquals(listOf("ab"), rows("ab\r"))
    }

    @Test
    fun `an empty payload has one empty row on line one`() {
        val idx = build("")
        assertEquals(1, idx.rowCount)
        assertEquals(1, idx.lineCount)
        assertEquals(0, idx.widestRow)
        assertEquals("", idx.rowText(src(""), 0))
        assertEquals(GutterMode.LINE_NUMBERS, idx.gutter)
    }

    @Test
    fun `only a single line wrapped into several rows shows byte offsets`() {
        assertEquals(GutterMode.BYTE_OFFSETS, build("x".repeat(250)).gutter)
        assertEquals(GutterMode.LINE_NUMBERS, build("short").gutter)
        assertEquals(GutterMode.LINE_NUMBERS, build("x".repeat(250) + "\ny", wrap = 100).gutter)
    }

    @Test
    fun `firstRowOfLine finds wrapped lines and answers rowCount past the last line`() {
        val wrapped = build("abcde\nf", wrap = 3) // rows: abc | de | f
        assertEquals(listOf(0, 2, 3), (0..2).map { wrapped.firstRowOfLine(it) })
        val oneLine = build("x".repeat(250)) // one line, three rows
        assertEquals(0, oneLine.firstRowOfLine(0))
        assertEquals(3, oneLine.firstRowOfLine(1))
    }

    @Test
    fun `polls for cancellation once per 64 KiB`() {
        var calls = 0
        RowIndex.build(ByteArraySource(ByteArray(3 * 64 * 1024) { 'x'.code.toByte() }), 100) {
            calls++
            true
        }
        assertEquals(3, calls)
    }

    @Test
    fun `tracks whether a row starts inside a JSON string`() {
        val s = """{"k":"0123456789","e":"a\"bc"}"""
        val idx = build(s, wrap = 8)
        // rows: {"k":"01 | 23456789 | ","e":" | a\"bc"}
        assertEquals(listOf(false, true, true, true), (0 until idx.rowCount).map { idx.inJsonStringAtRowStart[it] })
        val escaped = build("\"\\\"\"x\"ab", wrap = 4) // "\"" then x then "ab: rows "\"" | x"ab
        assertEquals(listOf(false, false), (0 until escaped.rowCount).map { escaped.inJsonStringAtRowStart[it] })
    }

    @Test
    fun `invalid bytes decode as replacement characters`() {
        val bytes = byteArrayOf(0x61, 0xFF.toByte(), 0x62)
        val idx = RowIndex.build(ByteArraySource(bytes), 100) { true }!!
        assertEquals("a�b", idx.rowText(ByteArraySource(bytes), 0))
    }

    @Test
    fun `cancellation returns null`() {
        var calls = 0
        assertNull(RowIndex.build(ByteArraySource(ByteArray(1_000_000) { 'x'.code.toByte() }), 100) { ++calls < 3 })
        // The third poll, at byte 128 KiB, sees the cancellation.
        assertEquals(3, calls)
    }

    @Test
    fun `25 MB minified JSON indexes in under 3 s`() {
        val unit = """{"id":12345,"name":"sensor-ä","v":[1,2,3]},""".encodeToByteArray()
        val bytes = ByteArray(25_000_000) { unit[it % unit.size] }
        val p = Payload.takeOwnership(bytes)
        repeat(2) { RowIndex.build(p, 100) { true } }
        var idx: RowIndex? = null
        val ms = measureTimeMillis { idx = RowIndex.build(p, 100) { true } }
        assertTrue(ms < PerfBudget.current.ms(3_000), "took $ms ms, budget ${PerfBudget.current.describe(3_000)}")
        assertFalse(idx!!.rowCount < 240_000)
        assertEquals(1, idx.lineCount)
    }
}
