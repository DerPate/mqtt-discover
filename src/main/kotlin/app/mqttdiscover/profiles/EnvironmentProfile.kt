package app.mqttdiscover.profiles

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.SubscriptionSpec
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import java.nio.file.Path

/** Persisted connection configuration. Secrets are never part of a profile (spec §7, §16). */
data class EnvironmentProfile(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val clientId: String,
    val version: MqttVersion,
    /** Required for [SecurityMode.TLS] and [SecurityMode.MTLS]. */
    val trust: TrustConfig?,
    /** Required for [SecurityMode.MTLS]. */
    val identity: IdentityReference?,
    val username: String?,
    val subscriptions: List<SubscriptionSpec>,
    // Defaults keep version-1 documents (written before D22) meaning TCP + mTLS.
    val transport: Transport = Transport.Tcp,
    val security: SecurityMode = SecurityMode.MTLS,
    val options: ConnectionOptions = ConnectionOptions(),
    val will: WillOptions = WillOptions(),
)

enum class SecurityMode { NONE, TLS, MTLS }

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(Transport.Tcp::class, name = "tcp"),
    JsonSubTypes.Type(Transport.WebSocket::class, name = "webSocket"),
)
sealed interface Transport {
    data object Tcp : Transport
    data class WebSocket(val path: String = DEFAULT_WEBSOCKET_PATH) : Transport
}

const val DEFAULT_WEBSOCKET_PATH = "/mqtt"

private const val MQTT_PORT = 1883
private const val MQTTS_PORT = 8883
private const val WS_PORT = 8080
private const val WSS_PORT = 8443

val DEFAULT_PORTS: Set<Int> = setOf(MQTT_PORT, MQTTS_PORT, WS_PORT, WSS_PORT)

fun defaultPort(transport: Transport, security: SecurityMode): Int = when (transport) {
    Transport.Tcp -> if (security == SecurityMode.NONE) MQTT_PORT else MQTTS_PORT
    is Transport.WebSocket -> if (security == SecurityMode.NONE) WS_PORT else WSS_PORT
}

val EnvironmentProfile.encrypted: Boolean get() = security != SecurityMode.NONE

/** Drops the trust and identity settings the security mode doesn't use, so they aren't saved. */
fun EnvironmentProfile.normalized(): EnvironmentProfile = copy(
    trust = trust.takeIf { security != SecurityMode.NONE },
    identity = identity.takeIf { security == SecurityMode.MTLS },
)

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(TrustConfig.CaFile::class, name = "caFile"),
    JsonSubTypes.Type(TrustConfig.SystemStore::class, name = "systemStore"),
)
sealed interface TrustConfig {
    data class CaFile(val path: Path) : TrustConfig
    data object SystemStore : TrustConfig
}

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(IdentityReference.PemFiles::class, name = "pem"),
    JsonSubTypes.Type(IdentityReference.Pkcs12::class, name = "pkcs12"),
)
sealed interface IdentityReference {
    data class PemFiles(val certificateChain: Path, val privateKey: Path) : IdentityReference
    data class Pkcs12(val bundle: Path, val alias: String?) : IdentityReference
}
