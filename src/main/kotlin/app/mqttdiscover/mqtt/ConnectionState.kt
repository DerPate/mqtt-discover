package app.mqttdiscover.mqtt

import app.mqttdiscover.core.MqttVersion
import java.nio.file.Path

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class SecretRequired(val profileId: String, val kind: SecretKind, val file: Path?, val error: String?) : ConnectionState
    data class Connecting(val profileId: String) : ConnectionState

    /** [unencryptedRemote]: this connection, as established, has no TLS and its host is not local (D22). */
    data class Connected(
        val profileId: String,
        val version: MqttVersion,
        val capabilities: BrokerCapabilities,
        val unencryptedRemote: Boolean = false,
        val live: LiveConnectionInfo? = null,
        val sessionPresent: Boolean = false,
    ) : ConnectionState
    data class Reconnecting(val profileId: String, val attempt: Int, val nextAttemptInMs: Long) : ConnectionState
    data object Disconnecting : ConnectionState
    data class Error(val profileId: String, val error: ConnectError) : ConnectionState
}
