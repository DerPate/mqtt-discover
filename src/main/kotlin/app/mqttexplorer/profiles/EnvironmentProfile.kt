package app.mqttexplorer.profiles

import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.core.SubscriptionSpec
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
    val trust: TrustConfig,
    val identity: IdentityReference,
    val username: String?,
    val subscriptions: List<SubscriptionSpec>,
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
