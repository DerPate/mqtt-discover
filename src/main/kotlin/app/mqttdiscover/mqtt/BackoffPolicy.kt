package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.ConnectionOptions
import kotlin.time.Duration.Companion.seconds

data class BackoffPolicy(val initialMs: Long = 1_000, val maxMs: Long = 30_000, val maxAttempts: Int = 10) {
    companion object {
        fun from(options: ConnectionOptions) = BackoffPolicy(
            options.initialDelaySeconds.seconds.inWholeMilliseconds,
            options.maxDelaySeconds.seconds.inWholeMilliseconds,
            options.reconnectAttempts,
        )
    }

    /** [attempt] is 1-based. */
    fun delayFor(attempt: Int): Long {
        var d = initialMs
        repeat(attempt - 1) { if (d < maxMs) d *= 2 }
        return d.coerceAtMost(maxMs)
    }
}
