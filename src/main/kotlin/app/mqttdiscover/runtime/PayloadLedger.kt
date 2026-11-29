package app.mqttdiscover.runtime

import app.mqttdiscover.core.ByteSource
import java.util.IdentityHashMap

enum class Holder { HISTORY, LATEST, PINNED, DRAFT, FORMATTED, COMPARE, EXPORT }

/**
 * Shared retained-memory accounting (spec §6): every distinct payload or property object is counted once however
 * many holders reference it. Keys are identities, not contents, because two deliveries with equal bytes are two
 * allocations. Owner thread only.
 */
class PayloadLedger(val budgetBytes: Long) {
    private class Hold(val bytes: Long) {
        val counts = IntArray(HOLDERS)
    }

    private val holds = IdentityHashMap<Any, Hold>()

    var usedBytes = 0L
        private set

    /** Per holder, how many objects that holder alone keeps; lets eviction skip work that would free nothing. */
    private val soleCounts = IntArray(HOLDERS)

    fun retain(p: ByteSource, h: Holder) = retainMetadata(p, p.size.toLong(), h)

    fun release(p: ByteSource, h: Holder) = releaseMetadata(p, h)

    /** Counts [bytes] for [identity] (for example a record's properties) once, however many holders retain it. */
    fun retainMetadata(identity: Any, bytes: Long, h: Holder) {
        val hold = holds.getOrPut(identity) { Hold(bytes).also { usedBytes += bytes } }
        change(hold.counts) { hold.counts[h.ordinal]++ }
    }

    fun releaseMetadata(identity: Any, h: Holder) {
        val hold = holds[identity] ?: return
        val counts = hold.counts
        if (counts[h.ordinal] == 0) return
        change(counts) { counts[h.ordinal]-- }
        if (counts.all { it == 0 }) {
            holds.remove(identity)
            usedBytes -= hold.bytes
        }
    }

    fun releaseAll(h: Holder) {
        val it = holds.values.iterator()
        while (it.hasNext()) {
            val hold = it.next()
            change(hold.counts) { hold.counts[h.ordinal] = 0 }
            if (hold.counts.all { c -> c == 0 }) {
                it.remove()
                usedBytes -= hold.bytes
            }
        }
    }

    fun isHeldOnlyBy(identity: Any, h: Holder): Boolean = holds[identity]?.let { soleHolder(it.counts) == h.ordinal } == true

    fun countHeldOnlyBy(h: Holder): Int = soleCounts[h.ordinal]

    /** Objects [h] holds, alone or shared with other holders. */
    fun countHeldBy(h: Holder): Int = holds.values.count { it.counts[h.ordinal] > 0 }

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
