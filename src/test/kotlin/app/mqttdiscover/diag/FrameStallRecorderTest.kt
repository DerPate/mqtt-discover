package app.mqttdiscover.diag

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameStallRecorderTest {
    private val ms = 1_000_000L

    @Test
    fun `one 300 ms gap counts as one stall`() {
        var t = 0L
        val r = FrameStallRecorder { t }
        repeat(100) {
            r.onFrame()
            t += 16 * ms
        }
        t += 284 * ms
        r.onFrame()
        repeat(10) {
            t += 16 * ms
            r.onFrame()
        }
        val s = r.snapshot()
        assertEquals(111, s.frames)
        assertEquals(1, s.stallsOver250Ms)
        assertEquals(300.0, s.maxGapMs)
        assertEquals(17.0, s.p95FrameGapMs)
    }

    @Test
    fun `a gap of exactly 250 ms is not a stall`() {
        var t = 0L
        val r = FrameStallRecorder { t }
        r.onFrame()
        t = 250 * ms
        r.onFrame()
        assertEquals(0, r.snapshot().stallsOver250Ms)
    }

    @Test
    fun `frames are timed on the recorder's own clock, not the frame clock's time base`() {
        var now = 40_000_000 * ms
        val r = FrameStallRecorder { now }
        r.onFrame()
        repeat(3) {
            now += 16 * ms
            r.onFrame()
        }
        val s = r.snapshot()
        assertEquals(0, s.stallsOver250Ms)
        assertEquals(16.0, s.maxGapMs)
    }

    @Test
    fun `no frames gives zeroes`() {
        assertEquals(FrameStats(0, 0.0, 0, 0.0), FrameStallRecorder().snapshot())
    }
}
