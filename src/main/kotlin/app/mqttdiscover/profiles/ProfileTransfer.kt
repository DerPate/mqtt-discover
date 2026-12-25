package app.mqttdiscover.profiles

import app.mqttdiscover.core.grouped
import com.fasterxml.jackson.databind.JsonNode
import org.jboss.logging.Logger
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.name
import kotlin.io.path.readBytes

/** Shown to the user as is. */
class ProfileTransferException(message: String, cause: Throwable? = null) : Exception(message, cause)

sealed interface ImportRead {
    /** [missingFiles]: certificate and key paths, per profile ID, that do not exist on this machine (design §3.8). */
    data class Ok(val profiles: List<EnvironmentProfile>, val missingFiles: Map<String, List<Path>>) : ImportRead
    data class Failed(val message: String) : ImportRead
}

/**
 * Selected profiles to and from a versioned MQTT Discover JSON envelope (design §3.8). It holds profile configuration
 * only: usernames, subscriptions, connection and Will settings and certificate paths, never passwords, key contents,
 * history, recent sends or saved messages. Reading and writing keep the same bounds, so every export can be imported.
 */
object ProfileTransfer {
    const val FORMAT = "mqtt-discover-profiles"
    const val FORMAT_VERSION = 1
    private const val MAX_BYTES = 16L * 1024 * 1024
    private const val MAX_PROFILES = 100
    private val LOG = Logger.getLogger(ProfileTransfer::class.java)

    private data class Envelope(val format: String, val formatVersion: Int, val profiles: List<EnvironmentProfile>)

    fun write(path: Path, profiles: List<EnvironmentProfile>) {
        val bytes = SettingsStore.mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(Envelope(FORMAT, FORMAT_VERSION, profiles))
        val limit = when {
            profiles.size > MAX_PROFILES -> "Exports are limited to $MAX_PROFILES profiles."
            bytes.size > MAX_BYTES -> "Profile exports are limited to ${MAX_BYTES.grouped()} bytes."
            else -> null
        }
        if (limit != null) throw ProfileTransferException(limit)
        val tmp = path.resolveSibling("${path.fileName}.part")
        try {
            Files.write(tmp, bytes)
            try {
                Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, REPLACE_EXISTING)
            }
            LOG.infof("Exported %d profiles", profiles.size)
        } catch (e: IOException) {
            // Best effort: the export failure is what the user needs to see, not a leftover part file.
            runCatching { Files.deleteIfExists(tmp) }
            throw ProfileTransferException("The profiles could not be exported: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    fun read(path: Path): ImportRead = try {
        if (path.fileSize() > MAX_BYTES) {
            ImportRead.Failed("Profile exports are limited to ${MAX_BYTES.grouped()} bytes.")
        } else {
            parse(SettingsStore.mapper.readTree(path.readBytes()))
        }
    } catch (e: IOException) {
        LOG.warnf("Profile import from %s can't be read", path.name)
        ImportRead.Failed("${path.name} can’t be read: ${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}")
    }

    private fun parse(root: JsonNode): ImportRead {
        envelopeProblem(root)?.let { return ImportRead.Failed(it) }
        val profiles = SettingsStore.mapper.treeToValue(root, Envelope::class.java).profiles
        val problem = contentProblem(profiles)
        return if (problem != null) {
            ImportRead.Failed(problem)
        } else {
            LOG.infof("Read %d profiles for import", profiles.size)
            ImportRead.Ok(profiles, profiles.associate { it.id to localFiles(it).filterNot(Path::exists) }.filterValues { it.isNotEmpty() })
        }
    }

    private fun envelopeProblem(root: JsonNode): String? {
        val version = root.path("formatVersion").asInt(0)
        return when {
            root.path("format").asText() != FORMAT -> "This is not an MQTT Discover profile export."
            version > FORMAT_VERSION -> "This export needs a newer MQTT Discover (format version $version)."
            root.path("profiles").size() > MAX_PROFILES -> "Exports are limited to $MAX_PROFILES profiles."
            else -> null
        }
    }

    /** Names may clash with existing profiles; the merge resolves that, so each profile is checked on its own. */
    private fun contentProblem(profiles: List<EnvironmentProfile>): String? = profiles.groupBy {
        it.id
    }.entries.firstOrNull { it.value.size > 1 }?.let { "The export contains profile ID ${it.key} more than once." }
        ?: profiles.firstNotNullOfOrNull { p ->
            ProfileValidator.validate(listOf(p), p).firstOrNull()?.let { "${p.name}: ${it.message}" }
        }

    private fun localFiles(p: EnvironmentProfile): List<Path> = buildList {
        (p.trust as? TrustConfig.CaFile)?.let { add(it.path) }
        when (val id = p.identity) {
            is IdentityReference.Pkcs12 -> add(id.bundle)

            is IdentityReference.PemFiles -> {
                add(id.certificateChain)
                add(id.privateKey)
            }

            null -> Unit
        }
    }
}
