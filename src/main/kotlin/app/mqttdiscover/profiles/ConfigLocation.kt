package app.mqttdiscover.profiles

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.Path
import kotlin.io.path.exists

object ConfigLocation {
    private const val APP_DIR = "mqtt-discover"

    /** Directory name before the app was renamed to mqtt-discover (2026-11-04). */
    private const val LEGACY_APP_DIR = "mqtt-explorer"

    fun profilesFile(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = configDirectory(osName, env, home).resolve("profiles.json")

    /** Linux `$XDG_STATE_HOME/mqtt-discover` or `~/.local/state/mqtt-discover`; Windows `%LOCALAPPDATA%\mqtt-discover\logs`. */
    fun logDirectory(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = if (osName.startsWith("Windows", ignoreCase = true)) {
        (env["LOCALAPPDATA"]?.let(::Path) ?: home.resolve("AppData/Local")).resolve(APP_DIR).resolve("logs")
    } else {
        (env["XDG_STATE_HOME"]?.takeIf { it.isNotBlank() }?.let(::Path) ?: home.resolve(".local/state")).resolve(APP_DIR)
    }

    /** The time of the last release check (D42); nothing else about the check is stored. */
    fun updateCheckFile(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = configDirectory(osName, env, home).resolve("update-check.txt")

    /** Named messages live next to the profiles, in their own file (design §3.6). */
    fun savedMessagesFile(profilesFile: Path): Path = profilesFile.resolveSibling("saved-messages.json")

    fun legacyProfilesFile(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = configBase(osName, env, home).resolve(LEGACY_APP_DIR).resolve("profiles.json")

    /**
     * Copies the profiles of the app's former name once, when [current] does not exist yet; [legacy] stays untouched.
     * The copy goes through a temporary file and an atomic move (spec §16), so a failed copy leaves no [current] behind
     * and the next start tries again. Returns whether a copy was made.
     */
    fun migrateLegacyProfiles(current: Path = profilesFile(), legacy: Path = legacyProfilesFile()): Boolean {
        if (current.exists() || !legacy.exists()) return false
        Files.createDirectories(current.parent)
        val tmp = Files.createTempFile(current.parent, "profiles", ".json.tmp")
        try {
            Files.write(tmp, Files.readAllBytes(legacy))
            Files.move(tmp, current, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
        return true
    }

    fun configDirectory(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = configBase(osName, env, home).resolve(APP_DIR)

    private fun configBase(osName: String, env: Map<String, String>, home: Path): Path =
        if (osName.startsWith("Windows", ignoreCase = true)) {
            env["APPDATA"]?.let(::Path) ?: home.resolve("AppData/Roaming")
        } else {
            env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }?.let(::Path) ?: home.resolve(".config")
        }
}
