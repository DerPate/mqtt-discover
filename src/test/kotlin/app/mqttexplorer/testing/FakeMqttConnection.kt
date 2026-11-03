package app.mqttexplorer.testing

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.MessageRecord
import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.Qos
import app.mqttexplorer.core.SubscriptionSpec
import app.mqttexplorer.mqtt.BrokerCapabilities
import app.mqttexplorer.mqtt.ConnectResult
import app.mqttexplorer.mqtt.ConnectionListener
import app.mqttexplorer.mqtt.MqttConnection
import app.mqttexplorer.mqtt.MqttConnectionFactory
import app.mqttexplorer.mqtt.SubscribeOutcome
import app.mqttexplorer.mqtt.UnsubscribeOutcome
import app.mqttexplorer.profiles.EnvironmentProfile
import app.mqttexplorer.tls.TlsMaterial
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** Scriptable in-memory broker: each created connection takes the next scripted connect result. */
class FakeBroker : MqttConnectionFactory {
    val connections = CopyOnWriteArrayList<FakeMqttConnection>()
    val connectResults = ArrayDeque<ConnectResult>()
    /** When set, connect() suspends until the gate completes. */
    var connectGate: CompletableDeferred<Unit>? = null
    /** When set, subscribe() suspends until the gate completes. */
    var subscribeGate: CompletableDeferred<Unit>? = null
    var unsubscribeGate: CompletableDeferred<Unit>? = null
    var subscribeResponder: (SubscriptionSpec) -> SubscribeOutcome = { SubscribeOutcome.Granted(it.filter, it.qos) }
    var receivedPassword: CharArray? = null
    /** The next connect reports a connection loss before it returns Connected (loss racing the CONNACK). */
    var loseOnNextConnect = false

    val last: FakeMqttConnection get() = connections.last()

    override fun create(
        profile: EnvironmentProfile,
        tls: TlsMaterial,
        generation: Generation,
        username: String?,
        password: CharArray?,
        listener: ConnectionListener,
    ): MqttConnection {
        receivedPassword = password
        return FakeMqttConnection(this, profile, generation, listener).also(connections::add)
    }
}

class FakeMqttConnection(
    private val broker: FakeBroker,
    val profile: EnvironmentProfile,
    override val generation: Generation,
    private val listener: ConnectionListener,
) : MqttConnection {
    override val version: MqttVersion = profile.version
    var disconnected = false
        private set
    val subscribeCalls = CopyOnWriteArrayList<List<SubscriptionSpec>>()
    val unsubscribeCalls = CopyOnWriteArrayList<List<String>>()
    private var nextId = 0L

    override suspend fun connect(): ConnectResult {
        broker.connectGate?.await()
        if (broker.loseOnNextConnect) {
            broker.loseOnNextConnect = false
            listener.onConnectionLost(RuntimeException("lost during connect"))
        }
        return broker.connectResults.removeFirstOrNull() ?: ConnectResult.Connected(BrokerCapabilities(Qos.EXACTLY_ONCE, true, null))
    }

    override suspend fun disconnect() {
        disconnected = true
    }

    override suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome> {
        subscribeCalls += specs
        broker.subscribeGate?.await()
        return specs.map(broker.subscribeResponder)
    }

    override suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> {
        unsubscribeCalls += filters
        broker.unsubscribeGate?.await()
        return filters.map(UnsubscribeOutcome::Removed)
    }

    fun emit(topic: String, payload: String = "x") = listener.onMessage(
        MessageRecord(++nextId, generation, topic, Instant.now(), System.nanoTime(), Payload.utf8(payload), payload.length, Qos.AT_MOST_ONCE, false, null),
    )

    fun loseConnection(cause: Throwable? = RuntimeException("network down")) = listener.onConnectionLost(cause)
}
