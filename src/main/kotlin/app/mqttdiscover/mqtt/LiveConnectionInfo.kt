package app.mqttdiscover.mqtt

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig

/**
 * What an established connection actually uses (R5): the profile as it was when this attempt started, at the
 * negotiated protocol version. Edits saved while connected apply only at the next connect. Holds no username,
 * password or key material.
 */
data class LiveConnectionInfo(
    val profileId: String,
    val profileName: String,
    val host: String,
    val port: Int,
    val version: MqttVersion,
    val transport: Transport,
    val security: SecurityMode,
    val trust: TrustConfig?,
    val identity: IdentityReference?,
) {
    val encrypted: Boolean get() = security != SecurityMode.NONE

    companion object {
        fun of(p: EnvironmentProfile, version: MqttVersion) =
            LiveConnectionInfo(p.id, p.name, p.host, p.port, version, p.transport, p.security, p.trust, p.identity)
    }
}
