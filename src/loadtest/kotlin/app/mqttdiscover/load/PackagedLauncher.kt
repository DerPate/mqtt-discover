package app.mqttdiscover.load

import java.nio.file.Files
import java.nio.file.Path

/** Reads the actual packaged launcher's settings so load evidence never substitutes guessed JVM arguments. */
fun readPackagedJvmArgs(appDirectory: Path, windows: Boolean): List<String> {
    val relativePath = if (windows) "app/mqtt-discover.cfg" else "lib/app/mqtt-discover.cfg"
    return Files.readAllLines(appDirectory.resolve(relativePath))
        .filter { it.startsWith("java-options=") }
        .map { it.removePrefix("java-options=") }
}
