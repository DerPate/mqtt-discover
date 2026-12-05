package app.mqttdiscover.workspace

import app.mqttdiscover.mqtt.IdentityClaim
import app.mqttdiscover.mqtt.IdentityGate
import app.mqttdiscover.profiles.EnvironmentProfile

/** [IdentityGate] of one workspace over the application's [ClientIdentityReservations]. */
class WorkspaceIdentityGate(
    private val reservations: ClientIdentityReservations,
    private val workspaceId: WorkspaceId,
    /** Display name of the workspace that holds an identity, for the conflict message. */
    private val ownerName: (WorkspaceId) -> String?,
) : IdentityGate {
    override fun acquire(profile: EnvironmentProfile): IdentityClaim {
        val key = BrokerClientKey.of(profile.host, profile.port, profile.clientId)
        reservations.tryAcquire(workspaceId, key)?.let { return IdentityClaim.Granted(it) }
        return IdentityClaim.Taken(ClientIdConflict.describe(key, reservations.owner(key)?.let(ownerName)))
    }
}

object ClientIdConflict {
    /** Names the holder and the way out (design §3.4: distinct client IDs per profile). */
    fun describe(key: BrokerClientKey, owner: String?): String {
        val holder = owner ?: "Another workspace"
        return "$holder is already connected to ${key.host}:${key.port} with client ID ${key.clientId}. " +
            "Give this profile a different client ID, or disconnect ${owner ?: "that workspace"} first."
    }
}
