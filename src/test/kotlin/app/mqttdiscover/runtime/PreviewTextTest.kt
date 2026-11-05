package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import kotlin.test.Test
import kotlin.test.assertEquals

class PreviewTextTest {
    private val limits = RuntimeLimits()

    private fun text(bytes: ByteArray) = (PreviewText.of(rec(payload = bytes), limits) as PreviewText.Text).text

    @Test
    fun `structural node has no preview`() {
        assertEquals(PreviewText.None, PreviewText.of(null, limits))
    }

    @Test
    fun `empty payload`() {
        assertEquals(PreviewText.Empty, PreviewText.of(rec(payload = ByteArray(0)), limits))
    }

    @Test
    fun `decodes only the first 2048 bytes and cuts at 140 chars without splitting a code point`() {
        val emoji = "🚀"
        val s = "a".repeat(139) + emoji + "tail"
        assertEquals("a".repeat(139), text(s.encodeToByteArray()))
        val long = ("é".repeat(1_023) + "€").encodeToByteArray() + ByteArray(5_000) { 'x'.code.toByte() }
        assertEquals("é".repeat(140), text(long))
        val cutInsideSequence = ByteArray(2_047) { 'b'.code.toByte() } + "€".encodeToByteArray()
        val big = RuntimeLimits(previewChars = 5_000)
        val t = (PreviewText.of(rec(payload = cutInsideSequence), big) as PreviewText.Text).text
        assertEquals("b".repeat(2_047), t)
    }

    @Test
    fun `newlines and tabs become spaces`() {
        assertEquals("a b c d", text("a\nb\tc\r\nd".encodeToByteArray()).replace("  ", " "))
        assertEquals("{ \"a\": 1 }", text("{\n\t\"a\": 1\n}".encodeToByteArray()).replace(Regex(" +"), " "))
    }

    @Test
    fun `whitespace runs collapse to one space`() {
        assertEquals("{ \"test\":123456 }", text("{\n    \"test\":123456\n}".encodeToByteArray()))
        assertEquals("a b", text("a\t\t b".encodeToByteArray()))
        assertEquals("x y", text(" \r\n x \n y\t ".encodeToByteArray()))
        assertEquals("a".repeat(70) + " " + "b".repeat(69), text(("a".repeat(70) + " ".repeat(500) + "b".repeat(200)).encodeToByteArray()))
    }

    @Test
    fun `invalid utf8 uses replacement characters`() {
        assertEquals("�(�", text(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte())))
    }

    @Test
    fun `large payload shows size label`() {
        val p = PreviewText.of(rec(payload = ByteArray(25_000_000) { 'z'.code.toByte() }), limits) as PreviewText.Large
        assertEquals("25.0 MB", p.sizeLabel)
        assertEquals("z".repeat(140), p.text)
    }

    @Test
    fun `rejected payload`() {
        assertEquals(PreviewText.NotRetained, PreviewText.of(rec(payload = null, size = 30_000_000), limits))
    }

    @Test
    fun `size labels use decimal units`() {
        assertEquals(
            listOf("0 B", "412 B", "1.2 kB", "999.9 kB", "1.0 MB", "25.0 MB", "4.00 GB"),
            listOf(0L, 412L, 1_200L, 999_900L, 1_000_000L, 25_000_000L, 4_000_000_000L).map(PreviewText::sizeLabel),
        )
    }
}
