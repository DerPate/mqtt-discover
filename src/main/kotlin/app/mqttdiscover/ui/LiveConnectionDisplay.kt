package app.mqttdiscover.ui

import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.LiveConnectionInfo
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.ui.publish.PublishTarget

/** The established connection of [active], or `null` when [state] is not connected for that profile. */
fun liveConnectionOf(active: EnvironmentProfile?, state: ConnectionState): LiveConnectionInfo? =
    (state as? ConnectionState.Connected)?.takeIf { active != null && it.profileId == active.id }?.let {
        it.live ?: LiveConnectionInfo.of(active!!, it.version)
    }

/**
 * Where a Send goes (R5): while connected, the endpoint the connection was established with; profile edits saved
 * meanwhile describe only the next connect.
 */
fun publishTarget(active: EnvironmentProfile?, state: ConnectionState): PublishTarget? {
    val p = active ?: return null
    val connected = state as? ConnectionState.Connected
    val live = liveConnectionOf(p, state)
    return if (live != null && connected != null) {
        PublishTarget(p.id, live.profileName, live.host, live.version, true, connected.capabilities)
    } else {
        PublishTarget(p.id, p.name, p.host, p.version, false, null)
    }
}
