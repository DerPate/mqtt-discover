package app.mqttdiscover.profiles

import app.mqttdiscover.mqtt.ConnectionAttemptMode

/** Saved D35 connection defaults, frozen with the profile at explicit Connect. Intervals are in seconds. */
data class ConnectionOptions(
    val keepAliveSeconds: Int = 30,
    val connectTimeoutSeconds: Int = 10,
    val autoReconnect: Boolean = true,
    val reconnectAttempts: Int = 10,
    val initialDelaySeconds: Int = 1,
    val maxDelaySeconds: Int = 30,
    val cleanSession: Boolean = true,
    val cleanStart: Boolean = true,
    val sessionExpirySeconds: Long = 0,
) {
    fun cleanStartFor(mode: ConnectionAttemptMode) = cleanStart && (mode == ConnectionAttemptMode.EXPLICIT || sessionExpirySeconds == 0L)

    internal fun validationErrors() = buildList {
        if (keepAliveSeconds !in KEEP_ALIVE) add(FieldError("keepAlive", "Enter a keepalive from 0 to 65,535 seconds."))
        if (connectTimeoutSeconds !in DELAY) add(FieldError("timeout", "Enter a connection timeout from 1 to 300 seconds."))
        if (autoReconnect) {
            if (reconnectAttempts !in ATTEMPTS) add(FieldError("attempts", "Enter 1 to 100 reconnect attempts."))
            if (initialDelaySeconds !in DELAY || maxDelaySeconds !in DELAY || maxDelaySeconds < initialDelaySeconds) {
                add(FieldError("delay", "Enter delays from 1 to 300 seconds, with maximum at least initial."))
            }
        }
        if (sessionExpirySeconds !in EXPIRY) add(FieldError("expiry", "Enter a session expiry from 0 to 4,294,967,295 seconds."))
    }

    private companion object {
        val KEEP_ALIVE = 0..65_535
        val DELAY = 1..300
        val ATTEMPTS = 1..100
        val EXPIRY = 0L..4_294_967_295L
    }
}
