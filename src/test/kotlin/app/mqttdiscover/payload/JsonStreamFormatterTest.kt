package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

class JsonStreamFormatterTest {
    private fun run(s: String, budget: Int = 16_000_000, isActive: () -> Boolean = { true }) =
        JsonStreamFormatter.format(ByteArraySource(s.encodeToByteArray()), budget, isActive = isActive)

    private fun fmt(s: String): String = when (val r = run(s)) {
        is FormatResult.Formatted -> r.output.copyRange(0, r.output.size).decodeToString()
        else -> fail("expected Formatted, got $r")
    }

    @Test
    fun `pretty prints with two-space indent`() {
        assertEquals("{\n  \"t\": 70.2,\n  \"a\": [\n    1,\n    2\n  ]\n}", fmt("""{"t":70.2,"a":[1,2]}"""))
    }

    @Test
    fun `keeps duplicate keys and number lexemes`() {
        val out = fmt("""{"a":1,"a":1e400,"b":12345678901234567890123,"c":1.50,"d":-0}""")
        assertTrue(out.contains("\"a\": 1,") && out.contains("\"a\": 1e400") && out.contains("12345678901234567890123"), out)
        assertTrue(out.contains("1.50") && out.contains("-0"), out)
    }

    @Test
    fun `keeps non-ASCII text and nested empties`() {
        assertEquals("{\n  \"ä\": \"🚀\",\n  \"e\": [ ],\n  \"o\": { }\n}", fmt("""{"ä":"🚀","e":[],"o":{}}"""))
    }

    @Test
    fun `deep nesting is unsupported, not invalid, and never overflows`() {
        assertEquals(FormatResult.Unsupported(FormatLimit.NESTING), run("[".repeat(10_000) + "]".repeat(10_000)))
    }

    @Test
    fun `a number beyond the length limit is unsupported, not invalid`() {
        assertEquals(FormatResult.Unsupported(FormatLimit.NUMBER), run("[" + "1".repeat(10_001) + "]"))
    }

    @Test
    fun `over budget returns TooLarge without parsing`() {
        assertEquals(FormatResult.TooLarge(20, 10), run("not json at all!!!!!", budget = 10))
    }

    @Test
    fun `formatted output above budget returns TooLarge`() {
        val r = run("[" + (1..200).joinToString(",") { "1" } + "]", budget = 500)
        assertIs<FormatResult.TooLarge>(r)
        assertEquals(500, r.budget)
        assertTrue(r.size > 500)
    }

    @Test
    fun `invalid json reports offset`() {
        val r = run("mps=1.2")
        assertIs<FormatResult.Invalid>(r)
        assertEquals(0, r.byteOffset)
        val r2 = run("""{"a":1,}""")
        assertIs<FormatResult.Invalid>(r2)
        assertEquals(7, r2.byteOffset)
    }

    @Test
    fun `trailing content after the root value is invalid`() {
        assertIs<FormatResult.Invalid>(run("""{"a":1} {"b":2}"""))
        assertIs<FormatResult.Invalid>(run("1 2"))
        assertIs<FormatResult.Formatted>(run(" 42 \n"))
    }

    @Test
    fun `empty input is Invalid with message`() {
        val r = run("")
        assertIs<FormatResult.Invalid>(r)
        assertTrue(r.message.isNotBlank())
        assertIs<FormatResult.Invalid>(run("   "))
    }

    @Test
    fun `cancellation`() {
        val big = "[" + (1..20_000).joinToString(",") + "]"
        var calls = 0
        assertEquals(FormatResult.Cancelled, run(big) { ++calls < 2 })
    }
}
