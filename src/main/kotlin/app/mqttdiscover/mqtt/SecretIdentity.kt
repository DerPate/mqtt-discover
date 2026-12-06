package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.normalized

/** Cache identity for the authentication context. Display names and unrelated connection options can change. */
@ConsistentCopyVisibility
data class SecretIdentity private constructor(
    val profileId: String,
    private val host: String,
    private val port: Int,
    private val username: String?,
    private val transport: Transport,
    private val security: SecurityMode,
    private val trust: TrustConfig?,
    private val identity: IdentityReference?,
) {
    override fun toString() = "SecretIdentity"

    companion object {
        fun of(profile: EnvironmentProfile): SecretIdentity = with(profile.normalized()) {
            SecretIdentity(id, host, port, username, transport, security, trust, identity)
        }
    }
}
