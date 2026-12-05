package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceId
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
 * when the count or byte bound is exceeded the oldest records are dropped and counted as ingress loss. Every queued
 * record also holds its share of the application-wide queue envelope (D34); a full envelope displaces this queue's own
 * oldest records, never another workspace's.
 */
class IngressQueue(
    private val limits: RuntimeLimits,
    private val budget: AppResourceBudget = AppResourceBudget(limits),
    val workspaceId: WorkspaceId = WorkspaceId.fresh(),
    private val clock: () -> Instant = Instant::now,
) {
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
        val size = estimatedBytes(accepted)
        lock.withLock {
            // One envelope above the whole bound (for example megabytes of User Properties) never enters the queue.
            if (size > limits.ingressMaxBytes) {
                countLoss(size)
                return
            }
            while (queue.size + 1 > limits.ingressMaxCount || bytes + size > limits.ingressMaxBytes) {
                if (queue.isEmpty()) break
                dropOldest(accepted)
            }
            while (!acquire(size)) {
                if (queue.isEmpty()) {
                    countLoss(size)
                    publishSize()
                    return
                }
                dropOldest(accepted)
            }
            queue.addLast(accepted)
            bytes += size
            publishSize()
        }
        wakeUp.trySend(Unit)
    }

    private fun dropOldest(accepted: MessageRecord) {
        val dropped = queue.removeFirst()
        val droppedSize = estimatedBytes(dropped)
        bytes -= droppedSize
        release(1, droppedSize)
        // A record of an earlier environment would be discarded on drain anyway; its loss is not the new workspace's.
        if (dropped.generation == accepted.generation) countLoss(droppedSize)
    }

    private fun acquire(size: Long): Boolean {
        if (!budget.tryAcquire(ResourceKind.INGRESS_COUNT, 1)) return false
        if (budget.tryAcquire(ResourceKind.INGRESS_BYTES, size)) return true
        budget.release(ResourceKind.INGRESS_COUNT, 1)
        return false
    }

    private fun release(count: Int, size: Long) {
        budget.release(ResourceKind.INGRESS_COUNT, count.toLong())
        budget.release(ResourceKind.INGRESS_BYTES, size)
    }

    private fun countLoss(size: Long) {
        counters.droppedCount.incrementAndGet()
        counters.droppedBytes.addAndGet(size)
        if (counters.lossSince.get() == null) counters.lossSince.set(clock())
    }

    fun drainTo(out: MutableList<MessageRecord>, max: Int): Int = lock.withLock {
        var n = 0
        var drained = 0L
        while (n < max) {
            val r = queue.removeFirstOrNull() ?: break
            drained += estimatedBytes(r)
            out += r
            n++
        }
        bytes -= drained
        release(n, drained)
        publishSize()
        n
    }

    suspend fun awaitNonEmpty() {
        while (lock.withLock { queue.isEmpty() }) wakeUp.receive()
    }

    fun clear() = lock.withLock {
        release(queue.size, bytes)
        queue.clear()
        bytes = 0
        publishSize()
    }

    private fun publishSize() {
        counters.queuedCount.set(queue.size.toLong())
        counters.queuedBytes.set(bytes)
    }

    companion object {
        /** Retained bytes only: a record whose payload was rejected costs its metadata and properties, not its announced size. */
        fun estimatedBytes(r: MessageRecord): Long = RecordFootprint.retainedBytes(r)
    }
}
