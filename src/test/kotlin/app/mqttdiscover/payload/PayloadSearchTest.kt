package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.Payload
import app.mqttdiscover.testing.PerfBudget
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PayloadSearchTest {
    private fun find(s: String, q: String, wrap: Int = 100, max: Int = 10_000): SearchResult {
        val src = ByteArraySource(s.encodeToByteArray())
        return PayloadSearch.find(src, RowIndex.build(src, wrap) { true }!!, q, max) { true }!!
    }

    @Test
    fun `ascii letters match case-insensitively`() {
        val r = find("Temp TEMP temp\nteMp", "temp")
        assertEquals(4, r.total)
        assertEquals(listOf(0, 0, 0, 1), r.matchRows.toList())
        assertEquals(false, r.truncated)
    }

    @Test
    fun `non-ASCII characters match exactly`() {
        assertEquals(0, find("Ärger", "ä").total)
        assertEquals(1, find("Ärger", "Ä").total)
        assertEquals(1, find("straße", "STRAẞE".replace("ẞ", "ß")).total)
    }

    @Test
    fun `a match spanning a wrap boundary is reported on its first row`() {
        val r = find("aaaaneedle", "needle", wrap = 6)
        assertEquals(listOf(0), r.matchRows.toList())
        assertEquals(1, r.total)
    }

    @Test
    fun `truncates at maxMatches`() {
        val r = find("x".repeat(50), "x", max = 10)
        assertEquals(10, r.total)
        assertTrue(r.truncated)
        assertEquals(10, r.matchRows.size)
    }

    @Test
    fun `no matches and empty query`() {
        assertEquals(0, find("abc", "zz").total)
        assertEquals(0, find("abc", "").total)
    }

    @Test
    fun `cancellation returns null`() {
        val src = ByteArraySource(ByteArray(1_000_000) { 'x'.code.toByte() })
        val idx = RowIndex.build(src, 100) { true }!!
        var calls = 0
        assertNull(PayloadSearch.find(src, idx, "y") { ++calls < 3 })
    }

    @Test
    fun `25 MB is scanned in under 2 s`() {
        val unit = """{"id":12345,"name":"sensor-ä","v":[1,2,3]},""".encodeToByteArray()
        val p = Payload.takeOwnership(ByteArray(25_000_000) { unit[it % unit.size] })
        val idx = RowIndex.build(p, 100) { true }!!
        repeat(2) { PayloadSearch.find(p, idx, "SENSOR-Ä") { true } }
        var r: SearchResult? = null
        val ms = measureTimeMillis { r = PayloadSearch.find(p, idx, "name\":\"sensor-x") { true } }
        assertTrue(ms < PerfBudget.current.ms(2_000), "took $ms ms, budget ${PerfBudget.current.describe(2_000)}")
        assertEquals(0, r!!.total)
    }
}
