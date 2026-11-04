package app.mqttdiscover.diag

import kotlin.test.Test
import kotlin.test.assertEquals

class CallbackRateRecorderTest {
    @Test
    fun `peak is the busiest whole second and the series keeps one entry per second`() {
        var now = 0L
        val r = CallbackRateRecorder { now }
        repeat(500) { r.onDelivery() }
        now = 1_000_000_000L
        repeat(2_100) { r.onDelivery() }
        now = 3_200_000_000L
        repeat(10) { r.onDelivery() }
        val s = r.snapshot()
        assertEquals(2_610, s.total)
        assertEquals(2_100, s.peakPerSecond)
        assertEquals(listOf(500L, 2_100L, 0L, 10L), s.perSecond)
    }

    @Test
    fun `series is bounded to the most recent seconds`() {
        var now = 0L
        val r = CallbackRateRecorder(maxSeconds = 3) { now }
        for (sec in 0 until 5) {
            now = sec * 1_000_000_000L
            repeat(sec + 1) { r.onDelivery() }
        }
        assertEquals(listOf(3L, 4L, 5L), r.snapshot().perSecond)
        assertEquals(5, r.snapshot().peakPerSecond)
    }
}
