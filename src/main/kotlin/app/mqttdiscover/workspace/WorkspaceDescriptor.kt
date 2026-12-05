package app.mqttdiscover.workspace

/** Persisted navigation only. A restored workspace always gets a fresh runtime ID. */
data class WorkspaceDescriptor(val id: WorkspaceId, val profileId: String)
