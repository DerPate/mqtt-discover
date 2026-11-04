package app.mqttexplorer.diag

data class FrameStats(val frames: Long, val p95FrameGapMs: Double, val stallsOver250Ms: Long, val maxGapMs: Double)

/**
 * Gaps between consecutive Compose frames, in 1 ms buckets up to 10 s; a gap above 250 ms is a stall (§17).
 * Frames are timed on [clock]: the frame time Compose passes to `withFrameNanos` starts on a different time base for
 * the first frame, which turned the first gap into the machine's uptime.
 */
class FrameStallRecorder(private val clock: () -> Long = System::nanoTime) {
    private val buckets = LongArray(BUCKETS)
    private var frames = 0L
    private var last = 0L
    private var gaps = 0L
    private var stalls = 0L
    private var maxGapNanos = 0L

    @Synchronized
    fun onFrame() {
        val nanos = clock()
        if (frames > 0) {
            val gap = (nanos - last).coerceAtLeast(0)
            buckets[(gap / 1_000_000).coerceAtMost(BUCKETS - 1L).toInt()]++
            gaps++
            if (gap > STALL_NANOS) stalls++
            maxGapNanos = maxOf(maxGapNanos, gap)
        }
        last = nanos
        frames++
    }

    @Synchronized
    fun snapshot(): FrameStats = FrameStats(frames, p95(), stalls, maxGapNanos / 1e6)

    private fun p95(): Double {
        if (gaps == 0L) return 0.0
        val target = kotlin.math.ceil(gaps * 0.95).toLong()
        var seen = 0L
        for (i in buckets.indices) {
            seen += buckets[i]
            if (seen >= target) return (i + 1).toDouble()
        }
        return BUCKETS.toDouble()
    }

    private companion object {
        const val BUCKETS = 10_001
        const val STALL_NANOS = 250_000_000L
    }
}
