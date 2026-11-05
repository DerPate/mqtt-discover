package app.mqttdiscover.publisher

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.PublishOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.jboss.logging.Logger

/** What the publisher UI needs from the publish service. */
interface PublishSink {
    val operations: StateFlow<List<PublishOperation>>
    fun send(draft: PublisherDraft, version: MqttVersion): SendResult
}

/**
 * Sends drafts on the connection that is active at Send and reports what the protocol said (spec §5 Dispatch and
 * feedback). A send is never rerouted or resent: when that connection closes first, the outcome is unknown.
 */
class PublishService(
    private val connections: ConnectionManager,
    private val scope: CoroutineScope,
    private val maxOutstanding: Int = 8,
    private val profileName: (String) -> String? = { null },
    private val serializer: CoroutineDispatcher = Dispatchers.Default,
) : PublishSink {
    private val lock = Any()
    private val _operations = MutableStateFlow<List<PublishOperation>>(emptyList())

    /** The last [KEPT] operations, newest first. */
    override val operations: StateFlow<List<PublishOperation>> = _operations.asStateFlow()

    // Guarded by lock.
    private var nextId = 0L
    private var outstanding = 0

    override fun send(draft: PublisherDraft, version: MqttVersion): SendResult {
        val env = name(draft.profileId)
        // Connection before state: the manager publishes a new connection before its Connected state, so a
        // connection read here can only belong to the profile the state names, never to a newer one.
        val conn = connections.activeConnection
        val state = connections.state.value
        val activeProfile = state.profileIdOrNull()
        if (activeProfile != null &&
            activeProfile != draft.profileId
        ) {
            return SendResult.Blocked("Not sent: $env is no longer the active environment.")
        }
        if (state !is ConnectionState.Connected || conn == null) return SendResult.Blocked("Not connected to $env.")
        val op = synchronized(lock) {
            if (outstanding >=
                maxOutstanding
            ) {
                return SendResult.Blocked("Wait for earlier messages to finish sending ($outstanding in progress).")
            }
            outstanding++
            PublishOperation(
                ++nextId, draft.profileId, env, conn.generation, draft.topic,
                DraftValidator.encodedPayloadBytes(
                    draft,
                ),
                draft.qos, draft.retain,
                OperationStatus.Sending,
            ).also(::record)
        }
        scope.launch(serializer) {
            val status = try {
                val request = DraftValidator.toRequest(draft, version)
                if (connections.activeConnection !== conn) {
                    OperationStatus.Failed("Not connected to $env.")
                } else {
                    when (val outcome = conn.publish(request)) {
                        is PublishOutcome.Acknowledged -> done(op, outcome.text)

                        PublishOutcome.Submitted -> done(op, "handed to the connection (QoS 0 has no acknowledgment)")

                        is PublishOutcome.Refused -> OperationStatus.Failed("Refused by $env: ${outcome.reason}.")

                        PublishOutcome.ConnectionLost -> {
                            val current = connections.state.value.profileIdOrNull()?.let(::name) ?: env
                            OperationStatus.Unknown(
                                "Outcome unknown: the connection to $env closed while sending. The message was not resent to $current.",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OperationStatus.Failed("Not sent: ${e.message ?: e.javaClass.simpleName}.")
            }
            when (status) {
                is OperationStatus.Done -> LOG.infof(
                    "Published to %s on %s: %d bytes, QoS %d, retain %s",
                    op.topic,
                    env,
                    op.bytes,
                    op.qos.code,
                    op.retain,
                )

                is OperationStatus.Failed -> LOG.warnf("Publish to %s on %s failed: %s", op.topic, env, status.message)

                is OperationStatus.Unknown -> LOG.warnf(
                    "Publish to %s on %s: outcome unknown (connection closed while sending)",
                    op.topic,
                    env,
                )

                else -> Unit
            }
            synchronized(lock) {
                outstanding--
                record(op.copy(status = status))
            }
        }
        return SendResult.Started(op)
    }

    private fun done(op: PublishOperation, ack: String): OperationStatus.Done = OperationStatus.Done(
        if (op.bytes == 0 && op.retain) {
            "Empty retained message published to ${op.topic} on ${op.profileName}: $ack. This clears the retained value on this exact topic."
        } else {
            "Published to ${op.topic} on ${op.profileName}: $ack."
        },
    )

    private fun record(op: PublishOperation) {
        _operations.value = (listOf(op) + _operations.value.filter { it.id != op.id }).sortedByDescending { it.id }.take(KEPT)
    }

    private fun name(profileId: String) = profileName(profileId) ?: profileId

    private fun ConnectionState.profileIdOrNull(): String? = when (this) {
        is ConnectionState.SecretRequired -> profileId
        is ConnectionState.Connecting -> profileId
        is ConnectionState.Connected -> profileId
        is ConnectionState.Reconnecting -> profileId
        is ConnectionState.Error -> profileId
        else -> null
    }

    private companion object {
        const val KEPT = 20
    }
}

private val LOG: Logger = Logger.getLogger(PublishService::class.java)
