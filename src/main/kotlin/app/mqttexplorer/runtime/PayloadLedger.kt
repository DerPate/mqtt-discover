package app.mqttexplorer.runtime

import app.mqttexplorer.core.ByteSource
import java.util.IdentityHashMap

enum class Holder { HISTORY, LATEST, PINNED, DRAFT, FORMATTED }

/**
 * Shared payload accounting (spec §6): every distinct payload object is counted once however many holders reference
 * it. Keys are identities, not contents, because two deliveries with equal bytes are two allocations. Owner thread only.
 */
class PayloadLedger(val budgetBytes: Long) {
    private val holds = IdentityHashMap<ByteSource, IntArray>()

    var usedBytes = 0L
        private set

    /** Per holder, how many payloads that holder alone keeps; lets eviction skip work that would free nothing. */
    private val soleCounts = IntArray(HOLDERS)

    fun retain(p: ByteSource, h: Holder) {
        val counts = holds.getOrPut(p) { IntArray(HOLDERS).also { usedBytes += p.size } }
        change(counts) { counts[h.ordinal]++ }
    }

    fun release(p: ByteSource, h: Holder) {
        val counts = holds[p] ?: return
        if (counts[h.ordinal] == 0) return
        change(counts) { counts[h.ordinal]-- }
        if (counts.all { it == 0 }) {
            holds.remove(p)
            usedBytes -= p.size
        }
    }

    fun releaseAll(h: Holder) {
        val it = holds.entries.iterator()
        while (it.hasNext()) {
            val (p, counts) = it.next()
            change(counts) { counts[h.ordinal] = 0 }
            if (counts.all { c -> c == 0 }) {
                it.remove()
                usedBytes -= p.size
            }
        }
    }

    fun isHeldOnlyBy(p: ByteSource, h: Holder): Boolean = holds[p]?.let { soleHolder(it) == h.ordinal } == true

    fun countHeldOnlyBy(h: Holder): Int = soleCounts[h.ordinal]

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

    fun bytesHeldOnlyBy(h: Holder): Long = holds.entries.sumOf { (p, counts) ->
        if (counts[h.ordinal] > 0 && counts.withIndex().all { (i, c) -> i == h.ordinal || c == 0 }) p.size.toLong() else 0L
    }

    private companion object {
        val HOLDERS = Holder.entries.size
    }
}
