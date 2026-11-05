package app.mqttdiscover.mqtt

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

    init {
        scope.launch {
            connections.connection.collect { c -> if (c == null) resetAll() else op { subscribeAll(c) } }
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

    fun edit(oldFilter: String, new: SubscriptionSpec): String? {
        val old = _subscriptions.value.firstOrNull { it.spec.filter == oldFilter } ?: return add(new)
        problem(new.filter, ignore = oldFilter)?.let { return it }
        val c = connections.activeConnection
        val wasSubscribed = old.status is SubscriptionStatus.Active || old.status is SubscriptionStatus.Pending
        _subscriptions.update { list ->
            list.map {
                if (it.spec.filter ==
                    oldFilter
                ) {
                    SubscriptionState(new, if (c != null) SubscriptionStatus.Pending else SubscriptionStatus.NotSubscribed)
                } else {
                    it
                }
            }
        }
        c?.let {
            op {
                if (wasSubscribed) unsubscribeQuietly(it, oldFilter)
                subscribe(it, listOf(new))
            }
        }
        return null
    }

    fun remove(filter: String) {
        val entry = _subscriptions.value.firstOrNull { it.spec.filter == filter } ?: return
        val c = connections.activeConnection
        if (c == null || (entry.status !is SubscriptionStatus.Active && entry.status !is SubscriptionStatus.Pending)) {
            _subscriptions.update { list -> list.filterNot { it.spec.filter == filter } }
            return
        }
        setStatus(filter, SubscriptionStatus.Removing)
        op {
            unsubscribeQuietly(c, filter)
            _subscriptions.update { list -> list.filterNot { it.spec.filter == filter && it.status == SubscriptionStatus.Removing } }
        }
    }

    fun matchesActive(topic: String): Boolean =
        _subscriptions.value.any { it.status is SubscriptionStatus.Active && TopicNames.matches(it.spec.filter, topic) }

    private fun problem(filter: String, ignore: String?): String? = TopicNames.validateFilter(filter)
        ?: "$filter is already in the list.".takeIf {
            _subscriptions.value.any { it.spec.filter == filter && it.spec.filter != ignore }
        }

    private fun op(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { lock.withLock { block() } }
    }

    private suspend fun subscribeAll(c: MqttConnection) {
        val specs = _subscriptions.value.filter { it.status != SubscriptionStatus.Removing }.map { it.spec }
        if (specs.isEmpty()) return
        _subscriptions.update { list ->
            list.map {
                if (it.status ==
                    SubscriptionStatus.Removing
                ) {
                    it
                } else {
                    it.copy(status = SubscriptionStatus.Pending)
                }
            }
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
        val byFilter = outcomes.associateBy { it.filter }
        _subscriptions.update { list ->
            if (connections.activeConnection !== c) return@update list
            list.map { s ->
                val o = byFilter[s.spec.filter]
                when {
                    o == null || s.status == SubscriptionStatus.Removing || s.spec !in specs -> s
                    o is SubscribeOutcome.Granted -> s.copy(status = SubscriptionStatus.Active(o.qos))
                    o is SubscribeOutcome.Refused -> s.copy(status = SubscriptionStatus.Failed(o.reason))
                    else -> s
                }
            }
        }
    }

    private suspend fun unsubscribeQuietly(c: MqttConnection, filter: String) {
        try {
            c.unsubscribe(listOf(filter))
            LOG.infof("Unsubscribed %s", filter)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The broker drops the subscription with the connection anyway; nothing else to undo.
        }
    }

    private fun setStatus(filter: String, status: SubscriptionStatus) =
        _subscriptions.update { list -> list.map { if (it.spec.filter == filter) it.copy(status = status) else it } }

    private fun resetAll() = _subscriptions.update { list ->
        list.filter { it.status != SubscriptionStatus.Removing }.map { it.copy(status = SubscriptionStatus.NotSubscribed) }
    }
}

private val LOG: Logger = Logger.getLogger(SubscriptionManager::class.java)
