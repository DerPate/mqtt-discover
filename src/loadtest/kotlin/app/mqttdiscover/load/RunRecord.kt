package app.mqttdiscover.load

import app.mqttdiscover.diag.LatencySummary
import app.mqttdiscover.diag.ReportDocument

data class GeneratorRecord(
    val connections: Int,
    val publishQos: Int,
    val retainedPreloadQos: Int,
    val topics: Int,
    val targetRatePerSecond: Int,
    val payloadBytes: Int,
    val retainedPreload: Int,
    val largePayloadBytes: Int,
    val sent: Long,
    val sendFailures: Long,
    val actualSendRatePerSecond: Double,
)

data class RunSummary(
    val received: Long,
    val processed: Long,
    val ingressLoss: Long,
    val payloadsRejected: Long,
    val historyEvicted: Long,
    val untrackedDeliveries: Long,
    val peakCallbackPerSecond: Long,
    /** Mean callback rate over the seconds that had any delivery; the burst gate reads this together with the peak. */
    val meanActiveCallbackPerSecond: Double,
    val latency: Map<String, LatencySummary>,
    val frameP95Ms: Double,
    val framesOver250Ms: Long,
    val peakResidentBytes: Long?,
    /** Least-squares slope of resident bytes over the last 10 minutes of samples. */
    val residentSlopeBytesPerMinuteLast10Min: Double?,
)

/** Everything §17 asks to record for one run, next to the app's own report.json. */
data class RunRecord(
    val scenario: String,
    val startedAt: String,
    val endedAt: String,
    val broker: String,
    val clientVersion: String?,
    val subscription: String,
    val subscriptionQos: Int,
    val appJvmArgs: List<String>,
    /** App directory directory when the run used the packaged launcher; null for a classpath run. */
    val appDir: String? = null,
    val appExitCode: Int?,
    /** Per-workspace counters of a multi-workspace run, in tab order. */
    val workspaces: List<app.mqttdiscover.diag.WorkspaceCounters> = emptyList(),
    val generator: GeneratorRecord,
    val summary: RunSummary?,
) {
    companion object {
        fun summarize(r: ReportDocument): RunSummary {
            val active = r.callbackRate.perSecond.filter { it > 0 }
            return RunSummary(
                received = r.counters.received,
                processed = r.counters.processed,
                ingressLoss = r.counters.ingressLoss,
                payloadsRejected = r.counters.payloadsRejected,
                historyEvicted = r.counters.historyEvicted,
                untrackedDeliveries = r.counters.untrackedDeliveries,
                peakCallbackPerSecond = r.callbackRate.peakPerSecond,
                meanActiveCallbackPerSecond = if (active.isEmpty()) 0.0 else active.average(),
                latency = r.latency,
                frameP95Ms = r.frames.p95FrameGapMs,
                framesOver250Ms = r.frames.stallsOver250Ms,
                peakResidentBytes = r.memory.peakResidentBytes,
                residentSlopeBytesPerMinuteLast10Min = slope(r),
            )
        }

        private fun slope(r: ReportDocument): Double? {
            val points = r.memory.samples.map {
                java.time.Instant.parse(it.at).epochSecond.toDouble() / 60.0 to it.residentBytes.toDouble()
            }
            val last = points.lastOrNull() ?: return null
            val window = points.filter { it.first >= last.first - 10.0 }
            if (window.size < 2) return null
            val mx = window.sumOf { it.first } / window.size
            val my = window.sumOf { it.second } / window.size
            val den = window.sumOf { (it.first - mx) * (it.first - mx) }
            return if (den == 0.0) null else window.sumOf { (it.first - mx) * (it.second - my) } / den
        }
    }
}
