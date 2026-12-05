package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.TopicNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jboss.logging.Logger

/**
 * Desired filters (the strip) versus what the broker granted. Strip edits affect the running session only and are
 * never written back to the profile (agreed layout, spec §14). Broker calls are serialized per manager; a result is
 * applied only while the connection it came from is still the active one.
 */
class SubscriptionManager(private val connections: ConnectionManager, private val scope: CoroutineScope) {
    private val _subscriptions = MutableStateFlow<List<SubscriptionState>>(emptyList())
    val subscriptions: StateFlow<List<SubscriptionState>> = _subscriptions.asStateFlow()

    private val lock = Mutex()

    /** Confirmed grants per broker session; survives reconnects, unlike the list's statuses (§3.7). */
    private val ledger = SessionSubscriptionLedger()

    @Volatile private var current: ActiveSession? = null

    init {
        scope.launch {
            connections.session.collect { s -> if (s == null) resetAll() else op { establish(s) } }
        }
    }

    fun load(desired: List<SubscriptionSpec>) {
        _subscriptions.value = desired.map { SubscriptionState(it, SubscriptionStatus.NotSubscribed) }
        connections.activeConnection?.let { c -> op { subscribeAll(c) } }
    }

    fun add(spec: SubscriptionSpec): String? {
        problem(spec.filter, ignore = null)?.let { return it }
        val c = connections.activeConnection
        _subscriptions.update {
            it +
                SubscriptionState(spec, if (c != null) SubscriptionStatus.Pending else SubscriptionStatus.NotSubscribed)
        }
        c?.let { op { subscribe(it, listOf(spec)) } }
        return null
    }

    /**
     * Unsubscribes the old filter first (D27). If the broker refuses or the call fails, the old filter stays in effect
     * and visible with the reason, and the replacement is not subscribed.
     */
    fun edit(oldFilter: String, new: SubscriptionSpec): String? {
        val old = _subscriptions.value.firstOrNull { it.spec.filter == oldFilter } ?: return add(new)
        problem(new.filter, ignore = oldFilter)?.let { return it }
        val c = connections.activeConnection
        if (c == null || !old.status.isEffective) {
            replace(old, SubscriptionState(new, if (c != null) SubscriptionStatus.Pending else SubscriptionStatus.NotSubscribed))
            c?.let { op { subscribe(it, listOf(new)) } }
        } else {
            replaceAfterUnsubscribe(c, old, new)
        }
        return null
    }

    private fun replaceAfterUnsubscribe(c: MqttConnection, old: SubscriptionState, new: SubscriptionSpec) {
        val removing = old.copy(status = SubscriptionStatus.Removing)
        replace(old, removing)
        op {
            val failure = unsubscribe(c, old.spec.filter)
            if (connections.activeConnection !== c) return@op
            if (failure != null) {
                replace(removing, old.copy(status = SubscriptionStatus.RemoveFailed(grantedOf(old), failure)))
            } else if (replace(removing, SubscriptionState(new, SubscriptionStatus.Pending))) {
                subscribe(c, listOf(new))
            }
        }
    }

    fun remove(filter: String) {
        val entry = _subscriptions.value.firstOrNull { it.spec.filter == filter } ?: return
        val c = connections.activeConnection
        if (c == null || !entry.status.isEffective) {
            _subscriptions.update { list -> list.filterNot { it.spec.filter == filter } }
            return
        }
        val removing = entry.copy(status = SubscriptionStatus.Removing)
        replace(entry, removing)
        op {
            val failure = unsubscribe(c, filter)
            if (connections.activeConnection !== c) return@op
            if (failure != null) {
                replace(removing, entry.copy(status = SubscriptionStatus.RemoveFailed(grantedOf(entry), failure)))
            } else {
                _subscriptions.update { list -> list.filterNot { it === removing } }
            }
        }
    }

    /** Traffic matches every filter the broker still applies, including one whose removal failed. */
    fun matchesActive(topic: String): Boolean = _subscriptions.value.any {
        (it.status is SubscriptionStatus.Active || it.status is SubscriptionStatus.RemoveFailed) &&
            TopicNames.matches(it.spec.filter, topic)
    }

    /** Swaps [from] for [to] only if [from] is still the very entry in the list (the intent has not changed since). */
    private fun replace(from: SubscriptionState, to: SubscriptionState): Boolean {
        var replaced = false
        _subscriptions.update { list ->
            replaced = list.any { it === from }
            if (replaced) list.map { if (it === from) to else it } else list
        }
        return replaced
    }

    private fun problem(filter: String, ignore: String?): String? = TopicNames.validateFilter(filter)
        ?: "$filter is already in the list.".takeIf {
            _subscriptions.value.any { it.spec.filter == filter && it.spec.filter != ignore }
        }

    private fun op(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { lock.withLock { block() } }
    }

    /** A new connection: reconcile the desired filters with what its broker session already holds. */
    private suspend fun establish(session: ActiveSession) {
        current = session
        val c = session.connection
        val knowledge = ledger.knowledge(session.key)
        if (!session.sessionPresent) ledger.startFresh(session.key)
        val delta = reconcile(_subscriptions.value.filter { !it.status.isLeaving }.map { it.spec }, session.sessionPresent, knowledge)
        val kept = delta.unchanged.associateBy { it.spec.filter }
        _subscriptions.update { list ->
            list.map { s ->
                when {
                    s.status.isLeaving -> s
                    s.spec.filter in kept -> s.copy(status = SubscriptionStatus.Active(kept.getValue(s.spec.filter).granted))
                    s.spec in delta.subscribe -> s.copy(status = SubscriptionStatus.Pending)
                    else -> s
                }
            }
        }
        val grants = (knowledge as? SubscriptionKnowledge.Known)?.grants.orEmpty()
        for (filter in delta.unsubscribe) {
            val failure = unsubscribe(c, filter) ?: continue
            val grant = grants.getValue(filter)
            // Still in effect on the broker: show it, with the reason, like any refused removal (D27).
            _subscriptions.update { list ->
                if (connections.activeConnection !== c || list.any { it.spec.filter == filter }) {
                    list
                } else {
                    list + SubscriptionState(grant.spec, SubscriptionStatus.RemoveFailed(grant.granted, failure))
                }
            }
        }
        if (delta.subscribe.isNotEmpty()) subscribe(c, delta.subscribe)
    }

    /** The session key of [c] while it is the current connection. */
    private fun keyOf(c: MqttConnection): SessionKey? = current?.takeIf { it.connection === c }?.key

    private suspend fun subscribeAll(c: MqttConnection) {
        val specs = _subscriptions.value.filter { !it.status.isLeaving }.map { it.spec }
        if (specs.isEmpty()) return
        _subscriptions.update { list ->
            list.map { if (it.status.isLeaving) it else it.copy(status = SubscriptionStatus.Pending) }
        }
        subscribe(c, specs)
    }

    private suspend fun subscribe(c: MqttConnection, specs: List<SubscriptionSpec>) {
        val outcomes = try {
            c.subscribe(specs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            specs.map { SubscribeOutcome.Refused(it.filter, e.message ?: e.javaClass.simpleName) }
        }
        for (o in outcomes) {
            when (o) {
                is SubscribeOutcome.Granted -> LOG.infof(
                    "Subscribed %s QoS %d: granted QoS %d",
                    o.filter,
                    specs.first {
                        it.filter ==
                            o.filter
                    }.qos.code,
                    o.qos.code,
                )

                is SubscribeOutcome.Refused -> LOG.warnf("Subscription %s refused: %s", o.filter, o.reason)
            }
        }
        record(c, specs, outcomes)
        val byFilter = outcomes.associateBy { it.filter }
        _subscriptions.update { list ->
            if (connections.activeConnection !== c) return@update list
            list.map { s ->
                val o = byFilter[s.spec.filter]
                when {
                    o == null || s.status.isLeaving || s.spec !in specs -> s
                    o is SubscribeOutcome.Granted -> s.copy(status = SubscriptionStatus.Active(o.qos))
                    o is SubscribeOutcome.Refused -> s.copy(status = SubscriptionStatus.Failed(o.reason))
                    else -> s
                }
            }
        }
    }

    /** Remembers what the broker granted on [c]'s session, for the next resume (§3.7). */
    private fun record(c: MqttConnection, specs: List<SubscriptionSpec>, outcomes: List<SubscribeOutcome>) {
        val key = keyOf(c) ?: return
        for (o in outcomes) {
            when (o) {
                is SubscribeOutcome.Granted -> specs.firstOrNull { it.filter == o.filter }?.let { ledger.granted(key, it, o.qos) }
                is SubscribeOutcome.Refused -> ledger.removed(key, o.filter)
            }
        }
    }

    /** `null` when the broker removed [filter], otherwise the reason it is still in effect. */
    private suspend fun unsubscribe(c: MqttConnection, filter: String): String? {
        val outcome = try {
            c.unsubscribe(listOf(filter)).firstOrNull { it.filter == filter }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warnf("Unsubscribe %s failed: %s", filter, e.message)
            return e.message ?: e.javaClass.simpleName
        }
        return when (outcome) {
            is UnsubscribeOutcome.Refused -> outcome.reason.also { LOG.warnf("Unsubscribe %s refused: %s", filter, it) }

            else -> null.also {
                LOG.infof("Unsubscribed %s", filter)
                keyOf(c)?.let { key -> ledger.removed(key, filter) }
            }
        }
    }

    private fun grantedOf(s: SubscriptionState): Qos = (s.status as? SubscriptionStatus.Active)?.granted
        ?: (s.status as? SubscriptionStatus.RemoveFailed)?.granted
        ?: s.spec.qos

    /** A filter being removed, or whose removal failed, ends with its connection. */
    private fun resetAll() = _subscriptions.update { list ->
        list.filterNot { it.status.isLeaving }
            .map { it.copy(status = SubscriptionStatus.NotSubscribed) }
    }
}

/** The broker applies this filter now (or is about to): removing it needs an UNSUBSCRIBE. */
private val SubscriptionStatus.isEffective: Boolean
    get() = this is SubscriptionStatus.Active || this == SubscriptionStatus.Pending || this is SubscriptionStatus.RemoveFailed

/** Being removed or meant to be gone: never (re)subscribed. */
private val SubscriptionStatus.isLeaving: Boolean
    get() = this == SubscriptionStatus.Removing || this is SubscriptionStatus.RemoveFailed

private val LOG: Logger = Logger.getLogger(SubscriptionManager::class.java)
