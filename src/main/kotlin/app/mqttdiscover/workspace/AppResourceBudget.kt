package app.mqttdiscover.workspace

import app.mqttdiscover.core.RuntimeLimits
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray

enum class ResourceKind {
    STORAGE_BYTES,
    INGRESS_BYTES,
    INGRESS_COUNT,
    HISTORY_COUNT,
    EXACT_TOPICS,
    STRUCTURE_BYTES,
    TRANSIENT_BYTES,
}

/** One nonblocking admission budget per application (D34, design §3.9). */
class AppResourceBudget(limits: RuntimeLimits) {
    private val caps = ResourceKind.entries.map { kind ->
        when (kind) {
            ResourceKind.STORAGE_BYTES -> limits.payloadBudgetBytes
            ResourceKind.INGRESS_BYTES -> limits.ingressMaxBytes
            ResourceKind.INGRESS_COUNT -> limits.ingressMaxCount.toLong()
            ResourceKind.HISTORY_COUNT -> limits.historyMaxCount.toLong()
            ResourceKind.EXACT_TOPICS -> limits.topologyMaxTopics.toLong()
            ResourceKind.STRUCTURE_BYTES -> limits.topologyBudgetBytes
            ResourceKind.TRANSIENT_BYTES -> limits.transientBudgetBytes
        }.coerceAtLeast(0)
    }.toLongArray()
    private val usage = AtomicLongArray(caps.size)
    private val workers = Semaphore(HEAVY_WORKERS)

    fun used(kind: ResourceKind): Long = usage.get(kind.ordinal)

    internal fun available(kind: ResourceKind): Long = caps[kind.ordinal] - used(kind)

    fun tryReserve(workspaceId: WorkspaceId, kind: ResourceKind, amount: Long): Reservation? =
        if (tryAcquire(kind, amount)) Reservation(workspaceId, kind, amount) else null

    /** Counter form of [tryReserve] for per-message paths; the caller returns exactly what it took with [release]. */
    fun tryAcquire(kind: ResourceKind, amount: Long): Boolean {
        require(amount >= 0)
        val index = kind.ordinal
        while (true) {
            val current = usage.get(index)
            if (amount > caps[index] - current) return false
            if (usage.compareAndSet(index, current, current + amount)) return true
        }
    }

    fun release(kind: ResourceKind, amount: Long) {
        if (amount > 0) check(usage.addAndGet(kind.ordinal, -amount) >= 0) { "released more ${kind.name} than reserved" }
    }

    /** Waiting is cancellable. Only workers, never callbacks or state owners, enter this queue. */
    suspend fun <T> withHeavyWork(block: suspend () -> T): T = workers.withPermit { block() }

    inner class Reservation internal constructor(val workspaceId: WorkspaceId, private val kind: ResourceKind, val amount: Long) :
        AutoCloseable {
        private val closed = AtomicBoolean()

        override fun close() {
            if (closed.compareAndSet(false, true)) release(kind, amount)
        }
    }

    private companion object {
        const val HEAVY_WORKERS = 2
    }
}

/** Runs [block] under the shared two-job limit when there is an application budget (tests may run without). */
suspend fun <T> AppResourceBudget?.heavyWork(block: suspend () -> T): T = this?.withHeavyWork(block) ?: block()

/**
 * Runs [block] with [bytes] of the transient envelope reserved for its buffers (design §3.9), released afterwards
 * whatever happens; null without running it when the envelope is short. Without a budget it always runs.
 */
suspend fun <T> AppResourceBudget?.withTransient(bytes: Long, block: suspend () -> T): T? {
    if (this == null) return block()
    if (!tryAcquire(ResourceKind.TRANSIENT_BYTES, bytes)) return null
    try {
        return block()
    } finally {
        release(ResourceKind.TRANSIENT_BYTES, bytes)
    }
}
