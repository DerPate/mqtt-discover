package app.mqttexplorer.diag

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

enum class LatencyStage { CALLBACK_TO_PROCESSED, PROCESSED_TO_HANDOFF, HANDOFF_TO_DISPLAY }

data class LatencySummary(val count: Long, val p50Ms: Double, val p95Ms: Double, val maxMs: Double)

/** Fixed 1 ms buckets from 0 to 10 s per stage; values above 10 s land in the last bucket but keep an exact max. */
class LatencyRecorder {
    private class Histogram {
        val buckets = AtomicLongArray(BUCKETS)
        val count = AtomicLong()
        val maxNanos = AtomicLong()
    }

    private val stages = LatencyStage.entries.associateWith { Histogram() }

    fun record(stage: LatencyStage, nanos: Long) {
        val h = stages.getValue(stage)
        val v = nanos.coerceAtLeast(0)
        h.buckets.incrementAndGet((v / 1_000_000).coerceAtMost(BUCKETS - 1L).toInt())
        h.count.incrementAndGet()
        h.maxNanos.accumulateAndGet(v, ::maxOf)
    }

    fun snapshot(): Map<LatencyStage, LatencySummary> = stages.mapValues { (_, h) ->
        val count = h.count.get()
        LatencySummary(count, percentile(h, count, 0.50), percentile(h, count, 0.95), h.maxNanos.get() / 1e6)
    }

    private fun percentile(h: Histogram, count: Long, q: Double): Double {
        if (count == 0L) return 0.0
        val target = kotlin.math.ceil(count * q).toLong().coerceAtLeast(1)
        var seen = 0L
        for (i in 0 until BUCKETS) {
            seen += h.buckets.get(i)
            if (seen >= target) return (i + 1).toDouble()
        }
        return BUCKETS.toDouble()
    }

    private companion object {
        const val BUCKETS = 10_001
    }
}
