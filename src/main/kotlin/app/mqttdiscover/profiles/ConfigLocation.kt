package app.mqttdiscover.profiles

import java.nio.file.Path
import kotlin.io.path.Path

object ConfigLocation {
    private const val APP_DIR = "mqtt-discover"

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

    fun configDirectory(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = if (osName.startsWith("Windows", ignoreCase = true)) {
        (env["APPDATA"]?.let(::Path) ?: home.resolve("AppData/Roaming")).resolve(APP_DIR)
    } else {
        (env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }?.let(::Path) ?: home.resolve(".config")).resolve(APP_DIR)
    }
}
