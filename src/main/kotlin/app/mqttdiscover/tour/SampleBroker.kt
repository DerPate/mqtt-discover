package app.mqttdiscover.tour

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.TopicNames
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionAttemptMode
import app.mqttdiscover.mqtt.ConnectionListener
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.mqtt.MqttConnectionFactory
import app.mqttdiscover.mqtt.PublishOutcome
import app.mqttdiscover.mqtt.PublishRequest
import app.mqttdiscover.mqtt.SubscribeOutcome
import app.mqttdiscover.mqtt.UnsubscribeOutcome
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.tls.TlsMaterial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * An in-process broker for the tour's sample workspace (D45): no socket, nothing leaves the process. After a
 * subscription it sends one retained message per matching [TourSample.topics] entry, then a live one every
 * [intervalMillis] while connected. Like a real client it only hands records to the listener.
 */
class SampleBroker(private val intervalMillis: Long = 250) : MqttConnectionFactory {
    override fun create(
        profile: EnvironmentProfile,
        tls: TlsMaterial?,
        generation: Generation,
        username: String?,
        password: CharArray?,
        listener: ConnectionListener,
    ): MqttConnection = SampleConnection(generation, listener, intervalMillis)
}

private class SampleConnection(
    override val generation: Generation,
    private val listener: ConnectionListener,
    private val intervalMillis: Long,
) : MqttConnection {
    override val version = MqttVersion.V5
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val filters = CopyOnWriteArraySet<String>()
    private val ids = AtomicLong()
    private var live: Job? = null

    override suspend fun connect(mode: ConnectionAttemptMode): ConnectResult =
        ConnectResult.Connected(BrokerCapabilities(Qos.EXACTLY_ONCE, true, null))

    override suspend fun disconnect() {
        scope.cancel()
    }

    override suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome> {
        val added = specs.map { it.filter }
        filters += added
        scope.launch {
            TourSample.topics.filter { t -> added.any { TopicNames.matches(it, t) } }.forEach { deliver(it, retain = true) }
            startLive()
        }
        return specs.map { SubscribeOutcome.Granted(it.filter, it.qos) }
    }

    override suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> {
        this.filters -= filters.toSet()
        return filters.map { UnsubscribeOutcome.Removed(it) }
    }

    override suspend fun publish(request: PublishRequest): PublishOutcome = when (request.qos) {
        Qos.AT_MOST_ONCE -> PublishOutcome.Submitted
        Qos.AT_LEAST_ONCE -> PublishOutcome.Acknowledged("PUBACK Success (0x00)")
        Qos.EXACTLY_ONCE -> PublishOutcome.Acknowledged("PUBREC Success (0x00)")
    }

    @Synchronized
    private fun startLive() {
        if (live != null) return
        live = scope.launch {
            while (isActive) {
                delay(intervalMillis)
                TourSample.topics.filter { t ->
                    filters.any { TopicNames.matches(it, t) }
                }.randomOrNull()?.let { deliver(it, retain = false) }
            }
        }
    }

    private fun deliver(topic: String, retain: Boolean) {
        val payload = Payload.utf8(samplePayload(topic))
        listener.onMessage(
            MessageRecord(
                ids.incrementAndGet(), generation, topic, Instant.now(), System.nanoTime(),
                payload, payload.size, Qos.AT_MOST_ONCE, retain, null,
            ),
        )
    }
}

/** Small payloads shaped like the mockup's samples. */
internal fun samplePayload(topic: String, now: Instant = Instant.now(), random: Random = Random): String {
    fun n(from: Double, to: Double) = "%.1f".format(java.util.Locale.ROOT, random.nextDouble(from, to))
    return when {
        topic.endsWith("/press/temp") -> """{"t":${n(from = 66.0, to = 74.0)},"unit":"C","sensor":"pt100-a","ts":"$now"}"""

        topic.endsWith("/press/state") -> if (random.nextInt(until = IDLE_ONE_IN) == 0) "IDLE" else "RUNNING"

        topic.endsWith("/conveyor/speed") -> """{"mps":${n(from = 0.8, to = 1.6)},"ts":"$now"}"""

        topic.endsWith(
            "/pose",
        ) -> """{"x":${n(from = -500.0, to = 500.0)},"y":${n(from = -500.0, to = 500.0)},"z":${n(from = 0.0, to = 900.0)},"ts":"$now"}"""

        topic == "plant/status" -> """{"shift":"B","lines":{"line-1":"RUNNING","line-2":"RUNNING","line-3":"IDLE"}}"""

        topic.endsWith("/gps") -> """{"lat":${n(from = 48.0, to = 49.0)},"lon":${n(from = 11.0, to = 12.0)},"ts":"$now"}"""

        topic.endsWith("/fuel") -> """{"pct":${n(from = 10.0, to = 100.0)}}"""

        else -> "{}"
    }
}

/** One sample press state in this many is IDLE. */
private const val IDLE_ONE_IN = 10
