package app.mqttdiscover.runtime

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.workspace.ResourceKind

/**
 * Admits a new payload and its MQTT 5 properties into the shared budget (spec §6, §15 step 3): evict the oldest history whose payload nothing
 * else holds, then drop the least-recently-active latest payloads (metadata stays; the history entry that becomes the
 * sole holder goes next), and only then decline the payload. Owner thread only.
 *
 * The workspace budget and the application-wide storage envelope (D34) both have to fit. This governor only evicts
 * its own workspace's data; when the application envelope is short, [onPressure] asks the other workspaces to reclaim
 * asynchronously and the current payload is declined as before.
 */
class MemoryGovernor(
    private val ledger: PayloadLedger,
    private val history: HistoryStore,
    private val index: TopicIndex,
    private val onPressure: (Long) -> Unit = {},
) {
    var latestPayloadsDropped = 0L
        private set
    var payloadsRejected = 0L
        private set
    var propertiesDropped = 0L
        private set

    /**
     * The whole record when payload and properties fit; otherwise the payload is declined first and the properties
     * are kept if they alone fit, else marked not retained (D24). Values are never truncated. What is returned is held
     * as [Holder.ADMISSION]; the caller releases that hold once index and history have taken the record.
     */
    fun admit(r: MessageRecord): MessageRecord {
        val payloadBytes = r.payload?.size?.toLong() ?: 0
        val propertyBytes = RecordFootprint.propertiesBytes(r.properties)
        if (makeRoom(payloadBytes + propertyBytes) && ledger.tryRetainRecord(r, Holder.ADMISSION)) return r
        var out = r
        if (r.payload != null) {
            payloadsRejected++
            out = out.copy(payload = null)
        }
        if (out.properties != null && !(makeRoom(propertyBytes) && ledger.tryRetainRecord(out, Holder.ADMISSION))) {
            propertiesDropped++
            out = out.copy(properties = null, propertiesDropped = true)
        }
        return out
    }

    /** Holds [bytes] for [identity] for a user-facing holder (draft, formatted view, comparison), evicting first. */
    fun hold(identity: Any, bytes: Long, h: Holder): Boolean {
        val more = ledger.additionalBytes(identity, bytes)
        return (more == 0L || makeRoom(more)) && ledger.tryRetainMetadata(identity, bytes, h)
    }

    /** Another workspace needs application storage: free up to [bytes] of this workspace's unprotected data. */
    fun reclaim(bytes: Long) {
        val target = ledger.usedBytes - bytes
        while (ledger.usedBytes > target) {
            if (!evictOne()) break
        }
    }

    private fun makeRoom(need: Long): Boolean {
        if (need > ledger.budgetBytes) return false
        while (ledger.usedBytes + need > ledger.budgetBytes || ledger.budget.available(ResourceKind.STORAGE_BYTES) < need) {
            if (evictOne()) continue
            val short = need - ledger.budget.available(ResourceKind.STORAGE_BYTES)
            if (short > 0) onPressure(short)
            return false
        }
        return true
    }

    private fun evictOne(): Boolean {
        if (history.evictOldestFreeing()) return true
        if (index.dropLeastRecentlyActiveLatest()) {
            latestPayloadsDropped++
            return true
        }
        return false
    }

    fun resetCounters() {
        latestPayloadsDropped = 0
        payloadsRejected = 0
        propertiesDropped = 0
    }
}
