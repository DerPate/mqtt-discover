package app.mqttexplorer.runtime

import java.time.Instant

data class StatusCounters(
    val receivedPerSecond: Double,
    val processed: Long,
    val queuedCount: Long,
    val queuedBytes: Long,
    val ingressLoss: Long,
    val payloadsRejected: Long,
    val untrackedDeliveries: Long,
    val historyCount: Long = 0,
    val historyBytes: Long = 0,
    val oldestHistoryAt: Instant? = null,
    val evicted: Long = 0,
    val latestPayloadsDropped: Long = 0,
    val residentBytes: Long? = null,
    val displayLagMs: Long,
) {
    companion object {
        val ZERO = StatusCounters(0.0, 0, 0, 0, 0, 0, 0, displayLagMs = 0)
    }
}
