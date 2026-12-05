package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.isValidUtf8
import java.util.Base64
import java.util.HexFormat
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EncodedPayloadRowsTest {
    /** Records the largest slice any row asked for, so a test can prove rows never expand the whole payload. */
    private class CountingSource(private val bytes: ByteArray) : ByteSource {
        var largestSlice = 0
        override val size get() = bytes.size
        override fun byteAt(index: Int) = bytes[index]
        override fun copyRange(from: Int, to: Int): ByteArray {
            largestSlice = maxOf(largestSlice, to - from)
            return bytes.copyOfRange(from, to)
        }
    }

    private fun bytes(n: Int) = ByteArray(n) { (it * 7 + 1).toByte() }

    private fun EncodedPayloadRows.all() = (0 until rowCount).map(::rowText)

    @Test
    fun base64FinalRowPadsCorrectlyWithoutWholePayloadExpansion() {
        val source = CountingSource(ByteArray(49) { 1 })
        val rows = EncodedPayloadRows(source, PayloadEncoding.BASE64)
        assertEquals(2, rows.rowCount)
        val finalEncodedRow = rows.rowText(1)
        assertEquals("AQ==", finalEncodedRow)
        assertEquals(64, rows.rowText(0).length)
        assertTrue(source.largestSlice <= 48)
    }

    @Test
    fun `hex rows show every byte value as spaced pairs with byte offsets`() {
        val all = ByteArray(256) { it.toByte() }
        val rows = EncodedPayloadRows(Payload.takeOwnership(all), PayloadEncoding.HEX)
        assertEquals(16, rows.rowCount)
        assertEquals("00 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d 0e 0f", rows.rowText(0))
        assertEquals("f0 f1 f2 f3 f4 f5 f6 f7 f8 f9 fa fb fc fd fe ff", rows.rowText(15))
        assertEquals(240, rows.rowStart(15))
        assertEquals(HexFormat.of().formatHex(all), rows.all().joinToString("") { it.replace(" ", "") })
    }

    @Test
    fun `boundary lengths round-trip in both encodings`() {
        for (n in listOf(0, 1, 2, 3, 15, 16, 17, 47, 48, 49)) {
            val original = bytes(n)
            val hex = EncodedPayloadRows(Payload.takeOwnership(original.copyOf()), PayloadEncoding.HEX)
            assertEquals((n + 15) / 16, hex.rowCount, "hex rows for $n")
            assertContentEquals(original, HexFormat.of().parseHex(hex.all().joinToString("") { it.replace(" ", "") }), "hex $n")

            val b64 = EncodedPayloadRows(Payload.takeOwnership(original.copyOf()), PayloadEncoding.BASE64)
            assertEquals((n + 47) / 48, b64.rowCount, "base64 rows for $n")
            assertContentEquals(original, Base64.getDecoder().decode(b64.all().joinToString("")), "base64 $n")
            assertEquals(Base64.getEncoder().encodeToString(original), b64.all().joinToString(""), "canonical padding for $n")
        }
    }

    @Test
    fun `text representations are not rows of bytes`() {
        for (encoding in listOf(PayloadEncoding.TEXT, PayloadEncoding.JSON)) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { EncodedPayloadRows(Payload.takeOwnership(bytes(1)), encoding) }
        }
    }

    @Test
    fun `utf-8 check streams over chunk boundaries and rejects malformed input`() {
        val euro = "€".encodeToByteArray()
        // Place the three-byte character across every position of a chunk boundary.
        for (pad in 0..3) {
            val text = ByteArray(8192 - pad) { 'a'.code.toByte() } + euro + "tail".encodeToByteArray()
            assertTrue(Payload.takeOwnership(text).isValidUtf8(), "pad $pad")
        }
        assertTrue(Payload.takeOwnership(ByteArray(0)).isValidUtf8())
        assertFalse(Payload.takeOwnership(byteArrayOf(0, -1, 127)).isValidUtf8())
        assertFalse(Payload.takeOwnership(euro.copyOf(2)).isValidUtf8(), "truncated sequence at the end")
        val source = CountingSource(ByteArray(100_000) { 'x'.code.toByte() })
        assertTrue(source.isValidUtf8())
        assertTrue(source.largestSlice <= 8192)
    }
}
