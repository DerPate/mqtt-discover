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
        assertTrue(calls >= 3)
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
        assertEquals(1, idx!!.lineCount)
    }
}
