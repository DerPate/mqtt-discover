package app.mqttdiscover.payload

import app.mqttdiscover.core.Payload
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PayloadCodecTest {
    private val limit = 1_000_000
    private val bytes = byteArrayOf(0, -1, 127)

    @Test
    fun `hex and base64 keep every byte and accept ASCII whitespace`() {
        for ((encoding, text) in listOf(PayloadEncoding.HEX to "00 ff\n7F", PayloadEncoding.BASE64 to "A\tP9/")) {
            assertContentEquals(bytes, assertIs<DecodeResult.Valid>(PayloadCodec.decode(text, encoding, limit)).payload.copyBytes())
        }
        for (encoding in PayloadEncoding.entries) {
            assertEquals(0, assertIs<DecodeResult.Valid>(PayloadCodec.decode("", encoding, limit)).payload.size)
        }
    }

    @Test
    fun `malformed binary editors and lossy text conversions have field errors`() {
        for (text in listOf("0", "0 0", "xx", "ｆｆ", "00\u00a0ff")) {
            assertIs<DecodeResult.Invalid>(PayloadCodec.decode(text, PayloadEncoding.HEX, limit), text)
        }
        for (text in listOf("AA", "A===", "AA=A", "AA==AA==", "AB==", "AAB=", "_w==", "-w==", "AA==\u00a0")) {
            assertIs<DecodeResult.Invalid>(PayloadCodec.decode(text, PayloadEncoding.BASE64, limit), text)
        }
        for (encoding in listOf(PayloadEncoding.TEXT, PayloadEncoding.JSON)) {
            assertIs<EncodeResult.Invalid>(PayloadCodec.encode(Payload.takeOwnership(bytes), encoding))
            assertIs<DecodeResult.Invalid>(PayloadCodec.decode("\uD800", encoding, limit))
        }
    }

    @Test
    fun `generated editor fits at the decoded limit and one more byte is rejected`() {
        val maximum = Payload.takeOwnership(ByteArray(limit) { it.toByte() })
        val over = Payload.takeOwnership(ByteArray(limit + 1))
        for (encoding in listOf(PayloadEncoding.HEX, PayloadEncoding.BASE64)) {
            val text = assertIs<EncodeResult.Valid>(PayloadCodec.encode(maximum, encoding)).text
            assertEquals(if (encoding == PayloadEncoding.HEX) 2_000_000 else 1_333_336, text.length)
            val spaces = " ".repeat(16_384)
            assertEquals(maximum, assertIs<DecodeResult.Valid>(PayloadCodec.decode(text + spaces, encoding, limit)).payload)
            assertIs<DecodeResult.Invalid>(PayloadCodec.decode(text + spaces + " ", encoding, limit))
            val tooLong = assertIs<EncodeResult.Valid>(PayloadCodec.encode(over, encoding)).text
            assertIs<DecodeResult.Invalid>(PayloadCodec.decode(tooLong, encoding, limit))
        }
    }
}
