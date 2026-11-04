package app.mqttdiscover.diag

data class CallbackRate(val total: Long, val peakPerSecond: Long, val perSecond: List<Long>)

/**
 * Deliveries counted at the MQTT callback, before the ingress queue (§17: measure at the callback, not at the
 * generator). Keeps one count per wall second for the most recent [maxSeconds] seconds.
 */
class CallbackRateRecorder(private val maxSeconds: Int = 3_600, private val clock: () -> Long = System::nanoTime) {
    private val series = ArrayDeque<Long>()
    private var origin: Long? = null
    private var currentSecond = 0L
    private var total = 0L
    private var peak = 0L

    @Synchronized
    fun onDelivery() {
        val now = clock()
        val start = origin ?: now.also { origin = it }
        val second = (now - start) / 1_000_000_000L
        if (series.isEmpty()) series.addLast(0)
        while (currentSecond < second) {
            series.addLast(0)
            currentSecond++
            if (series.size > maxSeconds) series.removeFirst()
        }
        val n = series.removeLast() + 1
        series.addLast(n)
        peak = maxOf(peak, n)
        total++
    }

    @Synchronized
    fun snapshot() = CallbackRate(total, peak, series.toList())
}
