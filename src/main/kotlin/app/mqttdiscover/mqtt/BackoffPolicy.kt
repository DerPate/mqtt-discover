package app.mqttdiscover.mqtt

data class BackoffPolicy(val initialMs: Long = 1_000, val maxMs: Long = 30_000, val maxAttempts: Int = 10) {
    /** [attempt] is 1-based. */
    fun delayFor(attempt: Int): Long {
        var d = initialMs
        repeat(attempt - 1) { if (d < maxMs) d *= 2 }
        return d.coerceAtMost(maxMs)
    }
}
