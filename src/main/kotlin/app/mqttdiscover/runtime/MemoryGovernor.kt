package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord

/**
 * Admits a new payload and its MQTT 5 properties into the shared budget (spec §6, §15 step 3): evict the oldest history whose payload nothing
 * else holds, then drop the least-recently-active latest payloads (metadata stays; the history entry that becomes the
 * sole holder goes next), and only then decline the payload. Owner thread only.
 */
class MemoryGovernor(private val ledger: PayloadLedger, private val history: HistoryStore, private val index: TopicIndex) {
    var latestPayloadsDropped = 0L
        private set
    var payloadsRejected = 0L
        private set
    var propertiesDropped = 0L
        private set

    /**
     * The whole record when payload and properties fit; otherwise the payload is declined first and the properties
     * are kept if they alone fit, else marked not retained (D24). Values are never truncated.
     */
    fun admit(r: MessageRecord): MessageRecord {
        val payloadBytes = r.payload?.size?.toLong() ?: 0
        val propertyBytes = RecordFootprint.propertiesBytes(r.properties)
        if (makeRoom(payloadBytes + propertyBytes)) return r
        var out = r
        if (r.payload != null) {
            payloadsRejected++
            out = out.copy(payload = null)
        }
        if (r.properties != null && !makeRoom(propertyBytes)) {
            propertiesDropped++
            out = out.copy(properties = null, propertiesDropped = true)
        }
        return out
    }

    private fun makeRoom(need: Long): Boolean {
        if (need > ledger.budgetBytes) return false
        while (ledger.usedBytes + need > ledger.budgetBytes) {
            if (history.evictOldestFreeing()) continue
            if (index.dropLeastRecentlyActiveLatest()) {
                latestPayloadsDropped++
                continue
            }
            return false
        }
        return true
    }

    fun resetCounters() {
        latestPayloadsDropped = 0
        payloadsRejected = 0
        propertiesDropped = 0
    }
}
