package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.EnvironmentProfile

/** Claims a profile's broker endpoint and client ID for one workspace before it connects (D34, design §3.4). */
fun interface IdentityGate {
    fun acquire(profile: EnvironmentProfile): IdentityClaim
}

sealed interface IdentityClaim {
    /** Held until [lease] is closed; closing it more than once is harmless. */
    class Granted(val lease: AutoCloseable) : IdentityClaim

    /** Another workspace holds the identity; [message] says which and what to do. */
    class Taken(val message: String) : IdentityClaim
}
