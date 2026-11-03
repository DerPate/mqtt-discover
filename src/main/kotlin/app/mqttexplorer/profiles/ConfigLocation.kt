package app.mqttexplorer.profiles

import java.nio.file.Path
import kotlin.io.path.Path

object ConfigLocation {
    private const val APP_DIR = "mqtt-explorer"

    fun profilesFile(
        osName: String = System.getProperty("os.name"),
        env: Map<String, String> = System.getenv(),
        home: Path = Path(System.getProperty("user.home")),
    ): Path = configDirectory(osName, env, home).resolve("profiles.json")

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
