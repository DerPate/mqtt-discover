package app.mqttdiscover.mqtt

import app.mqttdiscover.core.MqttVersion
import java.nio.file.Path

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class SecretRequired(val profileId: String, val kind: SecretKind, val file: Path?, val error: String?) : ConnectionState
    data class Connecting(val profileId: String) : ConnectionState
    data class Connected(val profileId: String, val version: MqttVersion, val capabilities: BrokerCapabilities) : ConnectionState
    data class Reconnecting(val profileId: String, val attempt: Int, val nextAttemptInMs: Long) : ConnectionState
    data object Disconnecting : ConnectionState
    data class Error(val profileId: String, val error: ConnectError) : ConnectionState
}
