package app.mqttdiscover.runtime

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import java.util.IdentityHashMap

/** [ADMISSION] is the governor's short hold between making room for a delivery and index/history taking it over. */
enum class Holder { HISTORY, LATEST, PINNED, DRAFT, FORMATTED, COMPARE, EXPORT, ADMISSION }

/**
 * Shared retained-memory accounting (spec §6): every distinct payload or property object is counted once however
 * many holders reference it. Keys are identities, not contents, because two deliveries with equal bytes are two
 * allocations. The first hold of an object also takes its bytes from the application-wide storage envelope (D34),
 * and the last release returns them. Owner thread only.
 */
class PayloadLedger(
    val budgetBytes: Long,
    internal val budget: AppResourceBudget = AppResourceBudget(RuntimeLimits(payloadBudgetBytes = budgetBytes)),
) {
    private class Hold(val bytes: Long) {
        val counts = IntArray(HOLDERS)
    }

    private val holds = IdentityHashMap<Any, Hold>()

    var usedBytes = 0L
        private set

    /** Per holder, how many objects that holder alone keeps; lets eviction skip work that would free nothing. */
    private val soleCounts = IntArray(HOLDERS)

    /**
     * Counts [bytes] for [identity] (for example a record's properties) once, however many holders retain it. A new
     * object that fits neither this workspace's nor the application's budget is refused without any change.
     */
    fun tryRetainMetadata(identity: Any, bytes: Long, h: Holder): Boolean {
        val hold = holds[identity] ?: run {
            if (bytes > budgetBytes - usedBytes || !budget.tryAcquire(ResourceKind.STORAGE_BYTES, bytes)) return false
            Hold(bytes).also {
                holds[identity] = it
                usedBytes += bytes
            }
        }
        change(hold.counts) { hold.counts[h.ordinal]++ }
        return true
    }

    /** What retaining [identity] would add: nothing when another holder already counts it. */
    fun additionalBytes(identity: Any, bytes: Long): Long = if (holds.containsKey(identity)) 0 else bytes

    fun releaseMetadata(identity: Any, h: Holder) {
        val hold = holds[identity] ?: return
        val counts = hold.counts
        if (counts[h.ordinal] == 0) return
        change(counts) { counts[h.ordinal]-- }
        if (counts.all { it == 0 }) {
            holds.remove(identity)
            free(hold)
        }
    }

    fun releaseAll(h: Holder) {
        val it = holds.values.iterator()
        while (it.hasNext()) {
            val hold = it.next()
            change(hold.counts) { hold.counts[h.ordinal] = 0 }
            if (hold.counts.all { c -> c == 0 }) {
                it.remove()
                free(hold)
            }
        }
    }

    fun isHeldOnlyBy(identity: Any, h: Holder): Boolean = holds[identity]?.let { soleHolder(it.counts) == h.ordinal } == true

    fun countHeldOnlyBy(h: Holder): Int = soleCounts[h.ordinal]

    /** Objects [h] holds, alone or shared with other holders. */
    fun countHeldBy(h: Holder): Int = holds.values.count { it.counts[h.ordinal] > 0 }

    private fun free(hold: Hold) {
        usedBytes -= hold.bytes
        budget.release(ResourceKind.STORAGE_BYTES, hold.bytes)
    }

    private inline fun change(counts: IntArray, mutate: () -> Unit) {
        soleHolder(counts).let { if (it >= 0) soleCounts[it]-- }
        mutate()
        soleHolder(counts).let { if (it >= 0) soleCounts[it]++ }
    }

    private fun soleHolder(counts: IntArray): Int {
        var sole = -1
        for (i in counts.indices) {
            if (counts[i] == 0) continue
            if (sole >= 0) return -1
            sole = i
        }
        return sole
    }

    fun bytesHeldOnlyBy(h: Holder): Long = holds.values.sumOf { hold ->
        if (soleHolder(hold.counts) == h.ordinal) hold.bytes else 0L
    }

    private companion object {
        val HOLDERS = Holder.entries.size
    }
}

/** Adds [h] to an object that is already held, or that fits both budgets; see [PayloadLedger.tryRetainMetadata]. */
fun PayloadLedger.retainMetadata(identity: Any, bytes: Long, h: Holder) {
    check(tryRetainMetadata(identity, bytes, h)) { "retained ${h.name} beyond the storage budget; admit it first" }
}

fun PayloadLedger.retain(p: ByteSource, h: Holder) = retainMetadata(p, p.size.toLong(), h)

fun PayloadLedger.tryRetain(p: ByteSource, h: Holder) = tryRetainMetadata(p, p.size.toLong(), h)

fun PayloadLedger.release(p: ByteSource, h: Holder) = releaseMetadata(p, h)
