package app.mqttdiscover.profiles

import app.mqttdiscover.workspace.WorkspaceDescriptor
import app.mqttdiscover.workspace.WorkspaceId

/** Version 2 (D22) added `transport` and `security`; version-1 documents read as TCP + mTLS. Version 3 adds connection settings (D35). */
const val CURRENT_SCHEMA_VERSION = 3

data class ProfilesDocument(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val profiles: List<EnvironmentProfile>,
    val lastActiveProfileId: String?,
    val window: WindowSettings? = null,
    val workspaces: List<WorkspaceDescriptor>? = null,
    val selectedWorkspaceId: WorkspaceId? = null,
)

data class WindowSettings(val width: Int, val height: Int, val treeWidthFraction: Float)
