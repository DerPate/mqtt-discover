package app.mqttdiscover.runtime

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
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
): MessageRecord =
    MessageRecord(id, generation, topic, Instant.now(), nanos, payload?.let(Payload::takeOwnership), size, Qos.AT_MOST_ONCE, false, null)

fun Payload.decodeUtf8(): String = copyBytes().decodeToString()
