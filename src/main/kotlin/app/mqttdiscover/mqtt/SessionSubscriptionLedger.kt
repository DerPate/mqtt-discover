package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec

/** A broker session is identified by endpoint and client ID; host names compare case-insensitively (design §3.7). */
@ConsistentCopyVisibility
data class SessionKey private constructor(val host: String, val port: Int, val clientId: String) {
    companion object {
        fun of(host: String, port: Int, clientId: String) = SessionKey(host.trim().lowercase(), port, clientId)
    }
}

data class Grant(val spec: SubscriptionSpec, val granted: Qos)

/** What this running workspace knows about a broker session's subscriptions. */
sealed interface SubscriptionKnowledge {
    /** Nothing: for example after an application restart, so the session's full inventory is not known. */
    data object Unknown : SubscriptionKnowledge

    data class Known(val grants: Map<String, Grant>) : SubscriptionKnowledge
}

/** Subscribes and unsubscribes to send after a connect, and the grants that stay as they are. */
data class SubscriptionDelta(val subscribe: List<SubscriptionSpec>, val unsubscribe: List<String>, val unchanged: List<Grant>)

/**
 * The four persistent-session policies of design §3.7: without a broker session everything is subscribed; a resumed
 * session whose grants are known keeps unchanged filters and applies only the differences, including removals that
 * could not be sent; a resumed session with unknown grants subscribes the desired filters and never claims that
 * anything was removed. A refused unsubscribe leaves its grant known, so it is retried on the next resume (D27).
 */
fun reconcile(desired: List<SubscriptionSpec>, sessionPresent: Boolean, knowledge: SubscriptionKnowledge): SubscriptionDelta {
    if (!sessionPresent || knowledge !is SubscriptionKnowledge.Known) return SubscriptionDelta(desired, emptyList(), emptyList())
    val unchanged = desired.mapNotNull { spec -> knowledge.grants[spec.filter]?.takeIf { it.spec == spec } }
    val keep = unchanged.map { it.spec }
    val wanted = desired.map { it.filter }.toSet()
    return SubscriptionDelta(desired.filterNot { it in keep }, knowledge.grants.keys.filterNot { it in wanted }, unchanged)
}

/** Grants and removals the broker confirmed, per session, for as long as the workspace runs. */
class SessionSubscriptionLedger {
    private val sessions = HashMap<SessionKey, MutableMap<String, Grant>>()

    @Synchronized
    fun knowledge(key: SessionKey): SubscriptionKnowledge =
        sessions[key]?.let { SubscriptionKnowledge.Known(it.toMap()) } ?: SubscriptionKnowledge.Unknown

    /** The broker reported no session: whatever was known about the old one is gone. */
    @Synchronized
    fun startFresh(key: SessionKey) {
        sessions[key] = LinkedHashMap()
    }

    @Synchronized
    fun granted(key: SessionKey, spec: SubscriptionSpec, qos: Qos) {
        sessions.getOrPut(key) { LinkedHashMap() }[spec.filter] = Grant(spec, qos)
    }

    @Synchronized
    fun removed(key: SessionKey, filter: String) {
        sessions[key]?.remove(filter)
    }
}
