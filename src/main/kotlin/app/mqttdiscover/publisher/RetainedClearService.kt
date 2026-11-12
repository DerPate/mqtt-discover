package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.grouped
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.mqtt.PublishOutcome
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import org.jboss.logging.Logger
import java.util.concurrent.atomic.AtomicInteger

/** Environment and connection a bulk retained clear is bound to; captured together with its scope (D28). */
data class ClearTarget(val profileId: String, val profileName: String, val generation: Generation, val connection: MqttConnection)

sealed interface ClearBatch {
    val target: ClearTarget
    val total: Int

    data class Running(override val target: ClearTarget, override val total: Int, val done: Int) : ClearBatch

    data class Finished(
        override val target: ClearTarget,
        override val total: Int,
        val sent: Int,
        val refused: List<Pair<String, String>>,
        val unknown: List<String>,
        val notSent: List<String>,
        val stopped: Boolean,
        /** Refused, unknown and not sent topics in their original order; what Retry the rest offers. */
        val leftovers: List<String>,
    ) : ClearBatch
}

/** Status-strip text; describes the publishes, never the broker's retained state (spec §5). */
fun ClearBatch.text(): String = when (this) {
    is ClearBatch.Running -> "Clearing retained: ${done.grouped()} of ${total.grouped()}…"

    is ClearBatch.Finished -> buildString {
        append("Sent empty retained messages to ${sent.grouped()} ${if (sent == 1) "topic" else "topics"} on ${target.profileName}")
        if (refused.isNotEmpty()) append("; ${refused.size.grouped()} refused (${refused.first().second})")
        if (unknown.isNotEmpty()) append("; ${unknown.size.grouped()} outcome unknown")
        if (notSent.isNotEmpty()) append("; ${notSent.size.grouped()} not sent")
        if (stopped) append(" (stopped)")
    }
}

/**
 * Sends one zero-byte retained QoS 1 publish per topic (D28), at most [window] at a time and independent of the
 * publisher's own limit. A publish goes out only while the captured connection is still the active one, so neither a
 * reconnect (same generation) nor an environment switch ever receives part of a batch.
 */
class RetainedClearService(
    private val connections: ConnectionManager,
    private val scope: CoroutineScope,
    private val factory: DraftFactory,
    private val profileName: (String) -> String?,
    private val window: Int = 8,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _batch = MutableStateFlow<ClearBatch?>(null)
    val batch: StateFlow<ClearBatch?> = _batch.asStateFlow()

    @Volatile
    private var stopRequested = false

    fun captureTarget(): ClearTarget? {
        // Connection before state, as in PublishService.send: a connection read here belongs to the profile the state names.
        val conn = connections.activeConnection ?: return null
        val state = connections.state.value as? ConnectionState.Connected ?: return null
        return ClearTarget(state.profileId, profileName(state.profileId) ?: state.profileId, conn.generation, conn)
    }

    fun isCurrent(t: ClearTarget): Boolean =
        connections.activeConnection === t.connection && (connections.state.value as? ConnectionState.Connected)?.profileId == t.profileId

    fun start(target: ClearTarget, topics: List<String>): Boolean {
        synchronized(this) {
            if (_batch.value is ClearBatch.Running || !isCurrent(target)) return false
            stopRequested = false
            _batch.value = ClearBatch.Running(target, topics.size, 0)
        }
        scope.launch(dispatcher) { run(target, topics) }
        return true
    }

    fun stop() {
        if (_batch.value is ClearBatch.Running) stopRequested = true
    }

    fun dismiss() {
        _batch.update { if (it is ClearBatch.Finished) null else it }
    }

    private suspend fun run(target: ClearTarget, topics: List<String>) {
        val outcomes = arrayOfNulls<Outcome>(topics.size)
        val done = AtomicInteger()
        val permits = Semaphore(window)
        // finally: an unexpected throw still ends the batch, so it never stays Running and blocks the next clear.
        try {
            coroutineScope {
                for ((i, topic) in topics.withIndex()) {
                    permits.acquire()
                    if (stopRequested || !isCurrent(target)) {
                        outcomes[i] = Outcome.NotSent
                        permits.release()
                        continue
                    }
                    launch {
                        try {
                            outcomes[i] = publish(target, topic)
                        } finally {
                            permits.release()
                            val n = done.incrementAndGet()
                            _batch.update { if (it is ClearBatch.Running && it.done < n) it.copy(done = n) else it }
                        }
                    }
                }
            }
        } finally {
            _batch.value = finish(target, topics, outcomes)
        }
    }

    // The connections map every publish failure to a PublishOutcome; nothing is caught here.
    private suspend fun publish(target: ClearTarget, topic: String): Outcome {
        val request = DraftValidator.toRequest(factory.retainedClear(topic, target.profileId), target.connection.version)
        return when (val o = target.connection.publish(request)) {
            is PublishOutcome.Acknowledged, PublishOutcome.Submitted -> Outcome.Sent
            is PublishOutcome.Refused -> Outcome.Refused(o.reason)
            PublishOutcome.ConnectionLost -> Outcome.Unknown
        }
    }

    private fun finish(target: ClearTarget, topics: List<String>, outcomes: Array<Outcome?>): ClearBatch.Finished {
        var sent = 0
        val refused = ArrayList<Pair<String, String>>()
        val unknown = ArrayList<String>()
        val notSent = ArrayList<String>()
        val leftovers = ArrayList<String>()
        for ((i, topic) in topics.withIndex()) {
            when (val o = outcomes[i] ?: Outcome.NotSent) {
                Outcome.Sent -> sent++

                is Outcome.Refused -> {
                    refused += topic to o.reason
                    LOG.warnf("Clear retained on %s refused by %s: %s", topic, target.profileName, o.reason)
                }

                Outcome.Unknown -> unknown += topic

                Outcome.NotSent -> notSent += topic
            }
            if (outcomes[i] != Outcome.Sent) leftovers += topic
        }
        val f = ClearBatch.Finished(target, topics.size, sent, refused, unknown, notSent, stopRequested, leftovers)
        LOG.infof(
            "Clear retained on %s: %d topics, %d sent, %d refused, %d outcome unknown, %d not sent%s",
            target.profileName,
            topics.size,
            sent,
            refused.size,
            unknown.size,
            notSent.size,
            if (stopRequested) " (stopped)" else "",
        )
        return f
    }

    private sealed interface Outcome {
        data object Sent : Outcome
        data class Refused(val reason: String) : Outcome
        data object Unknown : Outcome
        data object NotSent : Outcome
    }
}

private val LOG: Logger = Logger.getLogger(RetainedClearService::class.java)
