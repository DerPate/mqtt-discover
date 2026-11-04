package app.mqttexplorer.diag

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameStallRecorderTest {
    private val ms = 1_000_000L

    @Test
    fun `one 300 ms gap counts as one stall`() {
        val r = FrameStallRecorder()
        var t = 0L
        repeat(100) { r.onFrame(t); t += 16 * ms }
        t += 284 * ms
        r.onFrame(t)
        repeat(10) { t += 16 * ms; r.onFrame(t) }
        val s = r.snapshot()
        assertEquals(111, s.frames)
        assertEquals(1, s.stallsOver250Ms)
        assertEquals(300.0, s.maxGapMs)
        assertEquals(17.0, s.p95FrameGapMs)
    }

    @Test
    fun `a gap of exactly 250 ms is not a stall`() {
        val r = FrameStallRecorder()
        r.onFrame(0)
        r.onFrame(250 * ms)
        assertEquals(0, r.snapshot().stallsOver250Ms)
    }

    @Test
    fun `no frames gives zeroes`() {
        assertEquals(FrameStats(0, 0.0, 0, 0.0), FrameStallRecorder().snapshot())
    }
}
