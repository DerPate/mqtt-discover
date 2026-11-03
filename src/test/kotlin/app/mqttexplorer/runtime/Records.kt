package app.mqttexplorer.runtime

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.MessageRecord
import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.Qos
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
): MessageRecord = MessageRecord(id, generation, topic, Instant.now(), nanos, payload?.let(Payload::takeOwnership), size, Qos.AT_MOST_ONCE, false, null)

fun Payload.decodeUtf8(): String = copyBytes().decodeToString()
