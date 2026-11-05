package app.mqttdiscover.ui.about

import app.mqttdiscover.diag.BuildInfo
import java.nio.file.Path

/** What the About dialog shows and copies (spec §14, D19); no profile data, passwords or keys. */
data class AboutInfo(
    val version: String,
    val commit: String,
    val commitDate: String,
    val java: String,
    val os: String,
    val hivemqClient: String,
    val configDirectory: Path,
    val logDirectory: Path,
) {
    val shortCommit: String get() = Regex("([0-9a-f]{7})[0-9a-f]{33}(-dirty)?").matchEntire(commit)?.let {
        it.groupValues[1] +
            it.groupValues[2]
    }
        ?: commit

    fun asText(): String = """
        MQTT Discover $version
        Commit $commit ($commitDate)
        Java $java
        OS $os
        HiveMQ MQTT Client $hivemqClient
        Configuration $configDirectory
        Logs $logDirectory
    """.trimIndent()

    companion object {
        fun current(configDirectory: Path, logDirectory: Path) = AboutInfo(
            version = BuildInfo.version,
            commit = BuildInfo.commit,
            commitDate = BuildInfo.commitDate,
            java = "${System.getProperty("java.version")} · ${System.getProperty("java.vendor")}",
            os = "${System.getProperty("os.name")} ${System.getProperty("os.version")} · ${System.getProperty("os.arch")}",
            hivemqClient = BuildInfo.hivemqClientVersion,
            configDirectory = configDirectory,
            logDirectory = logDirectory,
        )
    }
}
