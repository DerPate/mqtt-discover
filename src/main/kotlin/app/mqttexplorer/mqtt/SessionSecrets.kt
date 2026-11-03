package app.mqttexplorer.mqtt

import java.util.concurrent.ConcurrentHashMap

enum class SecretKind { BUNDLE_PASSWORD, KEY_PASSWORD, USERNAME_PASSWORD }

/** In-memory secret cache for the app session; never persisted (spec §7). Removed arrays are zeroed. */
class SessionSecrets {
    private val values = ConcurrentHashMap<Pair<String, SecretKind>, CharArray>()

    fun get(profileId: String, kind: SecretKind): CharArray? = values[profileId to kind]

    fun put(profileId: String, kind: SecretKind, value: CharArray) {
        values.put(profileId to kind, value)?.takeIf { it !== value }?.fill('\u0000')
    }

    fun remove(profileId: String, kind: SecretKind) {
        values.remove(profileId to kind)?.fill('\u0000')
    }

    fun forget(profileId: String) {
        SecretKind.entries.forEach { remove(profileId, it) }
    }

    fun clearAll() {
        values.keys.toList().forEach { values.remove(it)?.fill('\u0000') }
    }
}
