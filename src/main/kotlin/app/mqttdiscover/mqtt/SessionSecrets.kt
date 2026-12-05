package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.EnvironmentProfile

enum class SecretKind { BUNDLE_PASSWORD, KEY_PASSWORD, USERNAME_PASSWORD }

/** Cache and caller own separate arrays. Evicting a saved identity cannot damage an established session's recovery. */
class SessionSecrets {
    private val values = mutableMapOf<Pair<SecretIdentity, SecretKind>, CharArray>()

    @Synchronized
    fun get(identity: SecretIdentity, kind: SecretKind): CharArray? = values[identity to kind]?.copyOf()

    @Synchronized
    fun put(identity: SecretIdentity, kind: SecretKind, value: CharArray) {
        values.put(identity to kind, value.copyOf())?.fill('\u0000')
    }

    @Synchronized
    fun remove(identity: SecretIdentity, kind: SecretKind) {
        values.remove(identity to kind)?.fill('\u0000')
    }

    @Synchronized
    fun retainProfiles(profiles: List<EnvironmentProfile>) {
        val current = profiles.mapTo(mutableSetOf(), SecretIdentity::of)
        values.keys.filter { it.first !in current }.forEach { (identity, kind) -> remove(identity, kind) }
    }

    @Synchronized
    fun clearAll() {
        values.values.forEach { it.fill('\u0000') }
        values.clear()
    }
}
