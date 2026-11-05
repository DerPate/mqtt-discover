package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.channels.Channel
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class IngressSnapshot(
    val queuedCount: Long,
    val queuedBytes: Long,
    val droppedCount: Long,
    val droppedBytes: Long,
    val payloadsRejected: Long,
    /** When the first ingress loss of this workspace happened; counts are incomplete from then on (§6). */
    val lossSince: Instant? = null,
)

class IngressCounters internal constructor() {
    internal val queuedCount = AtomicLong()
    internal val queuedBytes = AtomicLong()
    internal val droppedCount = AtomicLong()
    internal val droppedBytes = AtomicLong()
    internal val payloadsRejected = AtomicLong()
    internal val lossSince = AtomicReference<Instant?>()

    /** Loss and rejection counts belong to one workspace; queue gauges are not touched. */
    internal fun resetTotals() {
        droppedCount.set(0)
        droppedBytes.set(0)
        payloadsRejected.set(0)
        lossSince.set(null)
    }

    fun snapshot() = IngressSnapshot(
        queuedCount.get(),
        queuedBytes.get(),
        droppedCount.get(),
        droppedBytes.get(),
        payloadsRejected.get(),
        lossSince.get(),
    )
}

/**
 * Bounded hand-off from MQTT callback threads to the state owner (spec §6, §15 step 1). [offer] never blocks:
 * when the count or byte bound is exceeded the oldest records are dropped and counted as ingress loss.
 */
class IngressQueue(private val limits: RuntimeLimits, private val clock: () -> Instant = Instant::now) {
    private val lock = ReentrantLock()
    private val queue = ArrayDeque<MessageRecord>()
    private var bytes = 0L
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)
    val counters = IngressCounters()

    fun offer(record: MessageRecord) {
        val accepted = if (record.payload != null && record.payloadSize > limits.maxPayloadBytes) {
            counters.payloadsRejected.incrementAndGet()
            record.copy(payload = null)
        } else {
            record
        }
        lock.withLock {
            queue.addLast(accepted)
            bytes += estimatedBytes(accepted)
            while (queue.size > limits.ingressMaxCount || (bytes > limits.ingressMaxBytes && queue.size > 1)) {
                val dropped = queue.removeFirst()
                val size = estimatedBytes(dropped)
                bytes -= size
                // A record of an earlier environment would be discarded on drain anyway; its loss is not the new workspace's.
                if (dropped.generation != accepted.generation) continue
                counters.droppedCount.incrementAndGet()
                counters.droppedBytes.addAndGet(size)
                if (counters.lossSince.get() == null) counters.lossSince.set(clock())
            }
            publishSize()
        }
        wakeUp.trySend(Unit)
    }

    fun drainTo(out: MutableList<MessageRecord>, max: Int): Int = lock.withLock {
        var n = 0
        while (n < max) {
            val r = queue.removeFirstOrNull() ?: break
            bytes -= estimatedBytes(r)
            out += r
            n++
        }
        publishSize()
        n
    }

    suspend fun awaitNonEmpty() {
        while (lock.withLock { queue.isEmpty() }) wakeUp.receive()
    }

    fun clear() = lock.withLock {
        queue.clear()
        bytes = 0
        publishSize()
    }

    private fun publishSize() {
        counters.queuedCount.set(queue.size.toLong())
        counters.queuedBytes.set(bytes)
    }

    companion object {
        /** Retained bytes only: a record whose payload was rejected costs its metadata, not its announced size. */
        fun estimatedBytes(r: MessageRecord): Long = (r.payload?.size ?: 0) + 2L * r.topic.length + 128
    }
}
