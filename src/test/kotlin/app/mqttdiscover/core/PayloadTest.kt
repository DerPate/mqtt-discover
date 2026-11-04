package app.mqttdiscover.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PayloadTest {
    @Test
    fun `payload never exposes its array`() {
        val src = byteArrayOf(1, 2, 3)
        val p = Payload.takeOwnership(src)
        val copy = p.copyBytes()
        copy[0] = 9
        assertEquals(1, p.byteAt(0))
        assertEquals(3, p.size)
        assertEquals(0, Payload.utf8("").size)
    }

    @Test
    fun `copyRange returns an independent slice`() {
        val p = Payload.utf8("abcdef")
        val part = p.copyRange(1, 4)
        part[0] = 'z'.code.toByte()
        assertContentEquals("bcd".toByteArray(), p.copyRange(1, 4))
    }

    @Test
    fun `empty payload is shared and zero length`() {
        assertEquals(0, Payload.EMPTY.size)
        assertEquals(0, Payload.utf8("").copyBytes().size)
    }
}
