package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

private val ids = AtomicLong()

fun rec(
    topic: String = "a/b",
    text: String? = "x",
    id: Long = ids.incrementAndGet(),
    payload: ByteArray? = text?.encodeToByteArray(),
    size: Int = payload?.size ?: 0,
    generation: Generation = Generation(1),
    nanos: Long = System.nanoTime(),
    props: PublishProperties? = null,
): MessageRecord =
    MessageRecord(id, generation, topic, Instant.now(), nanos, payload?.let(Payload::takeOwnership), size, Qos.AT_MOST_ONCE, false, props)

/** MQTT 5 properties holding about [bytes] bytes of Correlation Data and a User Property value of [chars] characters. */
fun heavyProps(bytes: Int = 0, chars: Int = 0) = PublishProperties(
    correlationData = if (bytes > 0) Payload.takeOwnership(ByteArray(bytes)) else null,
    userProperties = if (chars > 0) listOf(UserProperty("k", "v".repeat(chars))) else emptyList(),
)

fun Payload.decodeUtf8(): String = copyBytes().decodeToString()
