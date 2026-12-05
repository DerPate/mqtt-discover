package app.mqttdiscover.workspace

import app.mqttdiscover.core.Generation

/** Origin of a deferred action. A local action can survive a reconnect and therefore has no attempt ID. */
data class WorkspaceIntent(val workspaceId: WorkspaceId, val generation: Generation, val attemptId: Long?, val revision: Long)
