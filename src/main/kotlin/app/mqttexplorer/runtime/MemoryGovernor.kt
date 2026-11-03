package app.mqttexplorer.runtime

import app.mqttexplorer.core.MessageRecord

/**
 * Admits a new payload into the shared budget (spec §6, §15 step 3): evict the oldest unpinned history, then drop the
 * least-recently-active latest payloads (metadata stays), and only then decline the payload. Owner thread only.
 */
class MemoryGovernor(private val ledger: PayloadLedger, private val history: HistoryStore, private val index: TopicIndex) {
    var latestPayloadsDropped = 0L
        private set
    var payloadsRejected = 0L
        private set

    fun admit(r: MessageRecord): MessageRecord {
        val need = r.payload?.size?.toLong() ?: return r
        if (need > ledger.budgetBytes) return reject(r)
        while (ledger.usedBytes + need > ledger.budgetBytes) {
            if (history.evictOldestUnpinned()) continue
            if (index.dropLeastRecentlyActiveLatest()) {
                latestPayloadsDropped++
                continue
            }
            return reject(r)
        }
        return r
    }

    fun resetCounters() {
        latestPayloadsDropped = 0
        payloadsRejected = 0
    }

    private fun reject(r: MessageRecord): MessageRecord {
        payloadsRejected++
        return r.copy(payload = null)
    }
}
