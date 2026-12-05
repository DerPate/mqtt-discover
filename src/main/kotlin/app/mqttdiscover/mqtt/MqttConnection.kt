package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.tls.TlsMaterial

enum class ConnectionAttemptMode { EXPLICIT, RECOVERY }

interface MqttConnection {
    val version: MqttVersion
    val generation: Generation
    suspend fun connect(mode: ConnectionAttemptMode = ConnectionAttemptMode.EXPLICIT): ConnectResult
    suspend fun disconnect()
    suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome>
    suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome>
    suspend fun publish(request: PublishRequest): PublishOutcome
}

fun interface MqttConnectionFactory {
    fun create(
        profile: EnvironmentProfile,
        /** `null` connects without TLS. */
        tls: TlsMaterial?,
        generation: Generation,
        username: String?,
        password: CharArray?,
        listener: ConnectionListener,
    ): MqttConnection
}

/** Called on MQTT client threads; implementations must only enqueue (spec §6). */
interface ConnectionListener {
    fun onMessage(record: MessageRecord)
    fun onConnectionLost(cause: Throwable?)
}

sealed interface ConnectResult {
    data class Connected(
        val capabilities: BrokerCapabilities,
        val sessionPresent: Boolean = false,
        val serverKeepAliveSeconds: Int? = null,
        val serverSessionExpirySeconds: Long? = null,
    ) : ConnectResult
    data class Failed(val error: ConnectError) : ConnectResult
}

/** Broker limits from CONNACK; all `null` on MQTT 3.1.1, which does not advertise them. */
data class BrokerCapabilities(val maximumQos: Qos?, val retainAvailable: Boolean?, val maximumPacketSize: Long?)

sealed interface SubscribeOutcome {
    val filter: String
    data class Granted(override val filter: String, val qos: Qos) : SubscribeOutcome
    data class Refused(override val filter: String, val reason: String) : SubscribeOutcome
}

sealed interface UnsubscribeOutcome {
    val filter: String
    data class Removed(override val filter: String) : UnsubscribeOutcome
    data class Refused(override val filter: String, val reason: String) : UnsubscribeOutcome
}
