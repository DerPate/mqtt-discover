package app.mqttdiscover.workspace

import java.util.UUID

/** Identifies one workspace lifetime, including when a saved profile is closed and opened again. */
@JvmInline
value class WorkspaceId(val value: String) {
    internal companion object {
        fun fresh() = WorkspaceId(UUID.randomUUID().toString())
    }
}
