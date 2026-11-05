package app.mqttdiscover.ui.profiles

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.ProfileValidator
import app.mqttdiscover.profiles.TrustConfig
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

/** Working copy edited by the profile dialog; nothing is persisted until [save] succeeds and the caller stores it. */
class ProfilesDialogState(
    initial: List<EnvironmentProfile>,
    private val activeProfileId: String?,
    private val tls: TlsMaterialLoader,
    private val random: Random = Random.Default,
) {
    var profiles by mutableStateOf(initial)
        private set
    private var selectedId by mutableStateOf(initial.firstOrNull { it.id == activeProfileId }?.id ?: initial.firstOrNull()?.id)
    val selected: EnvironmentProfile get() = profiles.first { it.id == selectedId }
    var error by mutableStateOf<String?>(null)
        private set
    var fileChecks by mutableStateOf<Map<FileField, FileCheck>>(emptyMap())
        private set

    init {
        if (profiles.isEmpty()) newProfile() else refreshChecks()
    }

    fun isActive(id: String) = id == activeProfileId

    fun select(id: String) {
        selectedId = id
        error = null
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

    /** Returns the profiles to store, or `null` with [error] set and the first invalid profile selected. */
    fun save(): List<EnvironmentProfile>? {
        for (p in profiles) {
            val problems = ProfileValidator.validate(profiles, p)
            if (problems.isNotEmpty()) {
                select(p.id)
                error = problems.first().message
                return null
            }
        }
        error = null
        return profiles
    }

    private fun refreshChecks() {
        val p = profiles.firstOrNull { it.id == selectedId } ?: return
        val paths = buildMap {
            (p.trust as? TrustConfig.CaFile)?.let { put(FileField.CA, it.path) }
            when (val id = p.identity) {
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
