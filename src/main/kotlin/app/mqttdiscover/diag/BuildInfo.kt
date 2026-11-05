package app.mqttdiscover.diag

import java.util.Properties

/** What this binary was built from; written by the `generateBuildInfo` Gradle task. */
object BuildInfo {
    private val props = Properties().apply {
        BuildInfo::class.java.getResourceAsStream("/app/mqttdiscover/build-info.properties")?.use(::load)
    }
    val version: String = props.getProperty("version", "unknown")
    val commit: String = props.getProperty("commit", "unknown")
    val commitDate: String = props.getProperty("commitDate", "unknown")
    val hivemqClientVersion: String = props.getProperty("hivemqClientVersion", "unknown")
}
