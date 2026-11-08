package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class JsonValidationTest {
    private fun run(s: String, isActive: () -> Boolean = { true }) =
        JsonValidation.validate(ByteArraySource(s.encodeToByteArray()), isActive)

    @Test
    fun `one complete root value is valid`() {
        assertEquals(JsonValidationResult.Valid, run("""{"a":[1,2,{"b":null}]}"""))
        assertEquals(JsonValidationResult.Valid, run("42"))
        assertEquals(JsonValidationResult.Valid, run(" \"x\" "))
    }

    @Test
    fun `duplicate keys stay valid`() {
        assertEquals(JsonValidationResult.Valid, run("""{"a":1,"a":2}"""))
    }

    @Test
    fun `malformed, truncated and trailing input is invalid`() {
        assertIs<JsonValidationResult.Invalid>(run("{\"a\":"))
        assertIs<JsonValidationResult.Invalid>(run("[1,2"))
        assertIs<JsonValidationResult.Invalid>(run("{} {}"))
        assertIs<JsonValidationResult.Invalid>(run("1 2"))
        assertIs<JsonValidationResult.Invalid>(run("hello"))
        assertIs<JsonValidationResult.Invalid>(run(""))
    }

    @Test
    fun `parser limits keep the formatter's Unsupported semantics`() {
        assertEquals(JsonValidationResult.Unsupported(FormatLimit.NESTING), run("[".repeat(1_001) + "]".repeat(1_001)))
        assertEquals(JsonValidationResult.Unsupported(FormatLimit.NUMBER), run("1".repeat(10_001)))
        assertEquals(
            run("[".repeat(1_001) + "]".repeat(1_001)).let { (it as JsonValidationResult.Unsupported).limit },
            (
                JsonStreamFormatter.format(ByteArraySource(("[".repeat(1_001) + "]".repeat(1_001)).encodeToByteArray()), 16_000_000) {
                    true
                } as FormatResult.Unsupported
                ).limit,
        )
    }

    @Test
    fun `amplifying nested input validates without formatting`() {
        // 999 nested arrays around 20,000 zeros: 41,997 source bytes that pretty-print to about 42 MB.
        val s = "[".repeat(999) + List(20_000) { "0" }.joinToString(",") + "]".repeat(999)
        assertEquals(41_997, s.length)
        assertEquals(JsonValidationResult.Valid, run(s))
    }

    @Test
    fun `cancellation is reported, not treated as text`() {
        val s = "[" + List(50_000) { "0" }.joinToString(",") + "]"
        assertEquals(JsonValidationResult.Cancelled, run(s) { false })
    }
}
