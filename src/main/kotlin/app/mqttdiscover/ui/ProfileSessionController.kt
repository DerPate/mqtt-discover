package app.mqttdiscover.ui

import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile

/**
 * When saved subscription defaults of the active profile reach the session (R7). Saved while idle, they load at
 * once (as before); saved while connected, they wait for the next explicit connect, as the "apply after you
 * reconnect" notice promises. Without a saved change, session-only strip edits survive an explicit reconnect, and
 * automatic recovery always resends the current list (SubscriptionManager). UI-independent; called on the UI thread.
 */
class ProfileSessionController(private val load: (List<SubscriptionSpec>) -> Unit) {
    private var pendingProfileId: String? = null
    private var pending: List<SubscriptionSpec>? = null

    /** After profiles were written; [before]/[after] are the active profile, [after] `null` when it was deleted. */
    fun onSaved(before: EnvironmentProfile?, after: EnvironmentProfile?, idle: Boolean) {
        if (after == null) {
            clear()
            return
        }
        if (idle) {
            clear()
            load(after.subscriptions)
        } else if (before?.subscriptions != after.subscriptions) {
            pendingProfileId = after.id
            pending = after.subscriptions
        }
    }

    /** Call right before an explicit Connect of [profile]. */
    fun beforeExplicitConnect(profile: EnvironmentProfile) {
        val specs = pending?.takeIf { pendingProfileId == profile.id } ?: return
        clear()
        load(specs)
    }

    /** A newly selected profile loads its own saved defaults; anything pending for the previous one is void. */
    fun onActiveProfileChanged(profileId: String?) {
        if (profileId != pendingProfileId) clear()
    }

    private fun clear() {
        pendingProfileId = null
        pending = null
    }
}
