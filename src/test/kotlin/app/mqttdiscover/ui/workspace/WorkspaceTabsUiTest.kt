package app.mqttdiscover.ui.workspace

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.workspace.WorkspaceId
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WorkspaceTabsUiTest {
    @Test
    fun `selecting and closing a tab identify the exact workspace`() = runComposeUiTest {
        val a = WorkspaceId("a")
        val b = WorkspaceId("b")
        val events = mutableListOf<Pair<String, WorkspaceId>>()
        setContent {
            AppTheme {
                WorkspaceTabs(
                    listOf(
                        WorkspaceTab(a, "Plant", ConnectionState.Reconnecting("p", 1, 1000), false),
                        WorkspaceTab(b, "Test", ConnectionState.Disconnected, false),
                    ),
                    a,
                    onSelect = { events += "select" to it },
                    onClose = { events += "close" to it },
                )
            }
        }
        onNodeWithText("Plant · Reconnecting").assertExists()
        onNodeWithText("Open workspace…").assertExists()
        onNodeWithTag("workspace-tab:b").performClick()
        onNodeWithTag("close-workspace:a").performClick()
        assertEquals(listOf("select" to b, "close" to a), events)
    }

    @Test
    fun `closing names what would be lost, in the mockup's words`() {
        val tab = WorkspaceTab(WorkspaceId("a"), "Plant", ConnectionState.Connecting("p"), false)
        assertEquals("Close this workspace and disconnect Plant and discard its draft?", closeWorkspaceMessage(tab, true))
        assertEquals("Close this workspace and disconnect Plant?", closeWorkspaceMessage(tab, false))
        assertEquals(
            "Close this workspace and discard its draft?",
            closeWorkspaceMessage(tab.copy(state = ConnectionState.Disconnected), true),
        )
        assertEquals(null, closeWorkspaceMessage(tab.copy(state = ConnectionState.Disconnected), false))
    }
}
