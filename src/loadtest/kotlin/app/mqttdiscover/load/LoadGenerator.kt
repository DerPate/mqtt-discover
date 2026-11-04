package app.mqttdiscover.load

import app.mqttdiscover.tls.TlsMaterial
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class Endpoint(val host: String, val port: Int, val tls: TlsMaterial?)

/**
 * Publishes over [connections] async MQTT 5 clients. Topic index i always goes through client i % connections, so
 * per-topic order holds; [maxInFlight] bounds unacknowledged sends.
 */
class LoadGenerator(endpoint: Endpoint, val connections: Int = 4, private val maxInFlight: Int = 2_000) : AutoCloseable {
    private val clients: List<Mqtt5AsyncClient> = (0 until connections).map { i ->
        var b = MqttClient.builder().useMqttVersion5().identifier("load-gen-$i-${UUID.randomUUID()}")
            .serverHost(endpoint.host).serverPort(endpoint.port)
        endpoint.tls?.let { tls ->
            val ssl = b.sslConfig().keyManagerFactory(tls.keyManagerFactory)
            b = (tls.trustManagerFactory?.let(ssl::trustManagerFactory) ?: ssl).applySslConfig()
        }
        b.buildAsync().also { it.connect().join() }
    }
    private val inFlight = Semaphore(maxInFlight)
    val sent = AtomicLong()
    val failed = AtomicLong()

    suspend fun publish(index: Long, topic: String, payload: ByteArray, qos: MqttQos = MqttQos.AT_MOST_ONCE, retain: Boolean = false) {
        inFlight.acquire()
        clients[(index % connections).toInt()].publishWith().topic(topic).qos(qos).retain(retain).payload(payload).send()
            .whenComplete { r, e ->
                if (e != null || r.error.isPresent) failed.incrementAndGet() else sent.incrementAndGet()
                inFlight.release()
            }
    }

    /** Sends [ratePerSecond] messages per second on a fixed schedule; a late tick catches up, never skips. */
    suspend fun paced(ratePerSecond: Int, duration: Duration, message: (Long) -> Pair<String, ByteArray>) {
        val start = System.nanoTime()
        val end = start + duration.toNanos()
        var n = 0L
        while (true) {
            val now = System.nanoTime()
            if (now >= end) break
            val due = (now - start) * ratePerSecond / 1_000_000_000L
            while (n < due) {
                val (topic, payload) = message(n)
                publish(n, topic, payload)
                n++
            }
            delay(5)
        }
    }

    suspend fun awaitAcknowledged() {
        repeat(maxInFlight) { inFlight.acquire() }
        repeat(maxInFlight) { inFlight.release() }
    }

    override fun close() {
        clients.forEach { runCatching { it.disconnect().join() } }
    }
}
