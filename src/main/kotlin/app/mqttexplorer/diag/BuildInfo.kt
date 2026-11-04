package app.mqttexplorer.diag

import java.util.Properties

/** What this binary was built from; written by the `generateBuildInfo` Gradle task. */
object BuildInfo {
    private val props = Properties().apply {
        BuildInfo::class.java.getResourceAsStream("/app/mqttexplorer/build-info.properties")?.use(::load)
    }
    val version: String = props.getProperty("version", "unknown")
    val commit: String = props.getProperty("commit", "unknown")
    val hivemqClientVersion: String = props.getProperty("hivemqClientVersion", "unknown")
}
