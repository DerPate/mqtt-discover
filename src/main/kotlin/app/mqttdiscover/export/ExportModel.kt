package app.mqttdiscover.export

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.runtime.StatusCounters
import kotlinx.coroutines.flow.StateFlow
import java.nio.file.Path

/** What an export covers (design §6.1): one exact topic, or a topic and everything below it. */
sealed interface ExportScope {
    val path: String

    data class Topic(override val path: String) : ExportScope
    data class Subtree(override val path: String) : ExportScope
}

/**
 * "For scripts" writes message lines only; "For sharing (Jira)" puts one header line first (design §6.2, §6.3), or, as
 * [SHARING_MARKDOWN], writes a readable summary and one section per message (D41).
 */
enum class ExportMode(val sharing: Boolean, val extension: String) {
    SCRIPTS(false, "jsonl"),
    SHARING(true, "jsonl"),
    SHARING_MARKDOWN(true, "md"),
}

/**
 * The environment named in a sharing header. It has no field for the client ID, the username, passwords or
 * certificate and key files, so none of them can reach an export (design §6.3).
 */
data class ExportSource(
    val profileName: String,
    val host: String,
    val port: Int,
    val transport: Transport,
    val security: SecurityMode,
    val mqttVersion: MqttVersion,
    val subscriptions: List<String>,
) {
    companion object {
        fun of(profile: EnvironmentProfile) = ExportSource(
            profileName = profile.name,
            host = profile.host,
            port = profile.port,
            transport = profile.transport,
            security = profile.security,
            mqttVersion = profile.version,
            subscriptions = profile.subscriptions.map { it.filter },
        )
    }
}

/** [source] and [gaps] fill the header and are used only when [ExportMode.sharing]. */
data class ExportRequest(
    val scope: ExportScope,
    val mode: ExportMode,
    val destination: Path,
    val source: ExportSource?,
    val gaps: StatusCounters?,
)

sealed interface ExportProgress {
    data class Running(val written: Int, val total: Int) : ExportProgress
    data class Done(val path: Path, val records: Int, val payloadsUnavailable: Int) : ExportProgress
    data class Failed(val path: Path, val message: String) : ExportProgress
    data class Cancelled(val path: Path) : ExportProgress
    data class NothingToExport(val path: String) : ExportProgress
}

interface ExportJob {
    val progress: StateFlow<ExportProgress>

    fun cancel()
}
