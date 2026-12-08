package app.mqttdiscover.ui.profiles

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.DEFAULT_PORTS
import app.mqttdiscover.profiles.DEFAULT_WEBSOCKET_PATH
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.ProfileValidator
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.defaultPort
import app.mqttdiscover.profiles.normalized
import app.mqttdiscover.tls.FileCheck
import app.mqttdiscover.tls.FileKind
import app.mqttdiscover.tls.TlsMaterialLoader
import java.nio.file.Path
import java.util.UUID
import kotlin.random.Random

enum class FileField(val kind: FileKind) {
    CA(
        FileKind.CA_CERTIFICATE,
    ),
    CERT(FileKind.CERTIFICATE_CHAIN),
    KEY(FileKind.PRIVATE_KEY),
    PFX(FileKind.PKCS12),
}

/** The tabs of the selected profile's settings (D39). */
enum class ProfileTab(val label: String) {
    GENERAL("General"),
    SECURITY("Security"),
    SUBSCRIPTIONS("Subscriptions"),
    ADVANCED("Advanced"),
    ;

    companion object {
        /** The tab showing the field a [app.mqttdiscover.profiles.FieldError] names. */
        fun of(field: String) = when (field) {
            "name", "host", "port", "clientId", "path" -> GENERAL
            "trust", "identity" -> SECURITY
            "subscriptions" -> SUBSCRIPTIONS
            else -> ADVANCED
        }
    }
}

/** Working copy edited by the profile dialog; nothing is persisted until [save] succeeds and the caller stores it. */
class ProfilesDialogState(
    initial: List<EnvironmentProfile>,
    private val activeProfileId: String?,
    private val tls: TlsMaterialLoader,
    private val random: Random = Random.Default,
    private val openProfileIds: Set<String> = emptySet(),
) {
    private var current by mutableStateOf(initial)

    /** Bumped by every change to [profiles]; an import preview applies only at the revision it was built from. */
    var revision by mutableStateOf(0L)
        private set

    var profiles: List<EnvironmentProfile>
        get() = current
        private set(value) {
            current = value
            revision++
        }
    private var selectedId by mutableStateOf(initial.firstOrNull { it.id == activeProfileId }?.id ?: initial.firstOrNull()?.id)
    val selected: EnvironmentProfile get() = profiles.first { it.id == selectedId }
    var error by mutableStateOf<String?>(null)
        internal set

    /** Kept when another profile is selected, so the same settings can be compared across profiles. */
    var tab by mutableStateOf(ProfileTab.GENERAL)

    /** The tab holding the field of [error] after a failed [save]; null otherwise. */
    var errorTab by mutableStateOf<ProfileTab?>(null)
        private set
    var fileChecks by mutableStateOf<Map<FileField, FileCheck>>(emptyMap())
        private set

    /** The WebSocket path of each profile switched to TCP in this dialog, restored when switching back. */
    private val webSocketPaths = mutableMapOf<String, String>()

    init {
        if (profiles.isEmpty()) newProfile() else refreshChecks()
    }

    fun isActive(id: String) = id == activeProfileId

    /** An applied import (design §3.8): the working copy only, saved with the dialog like any other edit. */
    fun replaceProfiles(next: List<EnvironmentProfile>) {
        profiles = next
        select(next.firstOrNull { it.id == selectedId }?.id ?: next.first().id)
    }

    fun select(id: String) {
        selectedId = id
        error = null
        errorTab = null
        refreshChecks()
    }

    fun newProfile() {
        val p = EnvironmentProfile(
            id = UUID.randomUUID().toString(),
            name = "New profile",
            host = "",
            port = 8883,
            clientId = "mqtt-discover-${random.nextInt(100, 1000)}",
            version = MqttVersion.V5,
            trust = TrustConfig.CaFile(Path.of("")),
            identity = IdentityReference.PemFiles(Path.of(""), Path.of("")),
            username = null,
            subscriptions = emptyList(),
        )
        profiles = profiles + p
        select(p.id)
    }

    fun duplicate() {
        val copy = selected.copy(id = UUID.randomUUID().toString(), name = "${selected.name} (copy)")
        profiles = profiles + copy
        select(copy.id)
    }

    fun delete() {
        errorTab = null
        if (selected.id in openProfileIds) {
            error = "Close the workspace using this profile before deleting it."
            return
        }
        if (selected.id == activeProfileId) {
            error = "This is the active profile. Switch to another profile before deleting it."
            return
        }
        profiles = profiles.filterNot { it.id == selectedId }
        if (profiles.isEmpty()) newProfile() else select(profiles.first().id)
    }

    fun update(transform: (EnvironmentProfile) -> EnvironmentProfile) {
        profiles = profiles.map { if (it.id == selectedId) transform(it) else it }
        refreshChecks()
    }

    fun setSecurity(security: SecurityMode) = update { it.copy(security = security).withDefaultPort(it) }

    fun setWebSocket(enabled: Boolean) = update {
        if (enabled == (it.transport is Transport.WebSocket)) return@update it
        val transport = if (enabled) {
            Transport.WebSocket(webSocketPaths[it.id] ?: (it.transport as? Transport.WebSocket)?.path ?: DEFAULT_WEBSOCKET_PATH)
        } else {
            (it.transport as? Transport.WebSocket)?.let { ws -> webSocketPaths[it.id] = ws.path }
            Transport.Tcp
        }
        it.copy(transport = transport).withDefaultPort(it)
    }

    /** Returns the profiles to store, or `null` with [error] set and the first invalid profile selected. */
    fun save(): List<EnvironmentProfile>? {
        for (p in profiles) {
            val problems = ProfileValidator.validate(profiles, p)
            if (problems.isNotEmpty()) {
                select(p.id)
                error = problems.first().message
                tab = ProfileTab.of(problems.first().field)
                errorTab = tab
                return null
            }
        }
        error = null
        errorTab = null
        return profiles.map { it.normalized() }
    }

    private fun refreshChecks() {
        val p = profiles.firstOrNull { it.id == selectedId } ?: return
        val paths = buildMap {
            if (p.security != SecurityMode.NONE) (p.trust as? TrustConfig.CaFile)?.let { put(FileField.CA, it.path) }
            when (val id = p.identity.takeIf { p.security == SecurityMode.MTLS }) {
                is IdentityReference.PemFiles -> {
                    put(FileField.CERT, id.certificateChain)
                    put(FileField.KEY, id.privateKey)
                }

                is IdentityReference.Pkcs12 -> put(FileField.PFX, id.bundle)

                null -> Unit
            }
        }
        fileChecks = paths.filterValues { it.toString().isNotBlank() }.mapValues { (field, path) -> tls.inspect(path, field.kind) }
    }
}

// A port the user typed is kept; only one of the default ports follows transport and security.
private fun EnvironmentProfile.withDefaultPort(before: EnvironmentProfile) =
    if (before.port in DEFAULT_PORTS) copy(port = defaultPort(transport, security)) else this

fun ProfilesDialogState.setPath(path: String) = update {
    if (it.transport is Transport.WebSocket) it.copy(transport = Transport.WebSocket(path)) else it
}
