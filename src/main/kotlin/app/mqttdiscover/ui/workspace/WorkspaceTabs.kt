package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.TourStop
import app.mqttdiscover.ui.tour.tourTarget
import app.mqttdiscover.workspace.WorkspaceId

internal data class WorkspaceTab(val id: WorkspaceId, val name: String, val state: ConnectionState, val closing: Boolean)

@Composable
internal fun WorkspaceTabs(
    tabs: List<WorkspaceTab>,
    selected: WorkspaceId?,
    onSelect: (WorkspaceId) -> Unit,
    onClose: (WorkspaceId) -> Unit,
    profiles: List<EnvironmentProfile> = emptyList(),
    onOpen: (EnvironmentProfile) -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().background(Tokens.panel).tourTarget(TourStop.WORKSPACES).padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tabs.forEach { tab ->
                key(tab.id) { WorkspaceTabItem(tab, selected == tab.id, { onSelect(tab.id) }, { onClose(tab.id) }) }
            }
        }
        OpenWorkspacePicker(profiles, onOpen)
    }
}

/** "Open workspace…": opens a profile's workspace, or focuses it when it is open already (mockup). */
@Composable
private fun OpenWorkspacePicker(profiles: List<EnvironmentProfile>, onOpen: (EnvironmentProfile) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToolButton("Open workspace…", { expanded = true }, enabled = profiles.isNotEmpty())
        DropdownMenu(expanded, { expanded = false }) {
            profiles.forEach { p ->
                DropdownMenuItem(text = { Text(p.name, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }, onClick = {
                    expanded = false
                    onOpen(p)
                })
            }
        }
    }
}

@Composable
private fun WorkspaceTabItem(tab: WorkspaceTab, active: Boolean, onSelect: () -> Unit, onClose: () -> Unit) {
    Row(
        Modifier.background(if (active) Tokens.accentSoft else Tokens.panel),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.testTag("workspace-tab:${tab.id.value}").semantics { selected = active }
                .clickable(enabled = !tab.closing, role = Role.Tab, onClick = onSelect).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${tab.name} · ${if (tab.closing) "Closing" else connectionLabel(tab.state)}",
                color = Tokens.text,
                fontSize = Tokens.uiSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "×",
            color = Tokens.muted,
            fontSize = Tokens.uiSize,
            modifier = Modifier.testTag("close-workspace:${tab.id.value}").semantics { contentDescription = "Close ${tab.name}" }
                .clickable(enabled = !tab.closing, role = Role.Button, onClick = onClose).padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

private fun connectionLabel(state: ConnectionState): String = when (state) {
    ConnectionState.Disconnected -> "Disconnected"
    ConnectionState.Disconnecting -> "Disconnecting"
    is ConnectionState.Connected -> "Connected"
    is ConnectionState.Connecting -> "Connecting"
    is ConnectionState.Error -> "Error"
    is ConnectionState.Reconnecting -> "Reconnecting"
    is ConnectionState.SecretRequired -> "Password needed"
}

/** "Close this workspace and disconnect … and discard its draft?" (mockup), or null when closing loses nothing. */
internal fun closeWorkspaceMessage(tab: WorkspaceTab, dirty: Boolean): String? {
    val consequences = buildList {
        if (tab.state != ConnectionState.Disconnected) add("disconnect ${tab.name}")
        if (dirty) add("discard its draft")
    }
    return if (consequences.isEmpty()) null else "Close this workspace and ${consequences.joinToString(" and ")}?"
}
