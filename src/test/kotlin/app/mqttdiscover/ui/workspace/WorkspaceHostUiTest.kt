package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.ui.AppDocument
import app.mqttdiscover.ui.theme.AppTheme
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspaceHostUiTest {
    @TempDir
    lateinit var dir: Path

    private val plant = sampleProfile(id = "a", name = "Plant").copy(security = SecurityMode.NONE, clientId = "plant-client")
    private val fleet = sampleProfile(id = "b", name = "Fleet").copy(security = SecurityMode.NONE, clientId = "fleet-client")

    @Test
    fun `tabs keep their own connection and draft, and only the selected one is acted on`() = runComposeUiTest {
        val broker = FakeBroker()
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            graph.profileStore.save(ProfilesDocument(profiles = listOf(plant, fleet), lastActiveProfileId = "a"))
            val document = AppDocument(graph.profileStore.load())
            graph.workspaces.restore(document.doc)
            setContent { AppTheme { Box(Modifier.size(1_400.dp, 900.dp)) { WorkspaceHost(graph, document, 0.5f, {}, null) } } }
            val a = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            a.connections.connect(plant)
            waitUntil(timeoutMillis = 5_000) { a.connections.state.value is ConnectionState.Connected }
            a.publisher.edit { it.copy(topic = "plant/cmd") }

            onNodeWithText("Open workspace…").performClick()
            onAllNodesWithText("Fleet").onLast().performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Fleet · Disconnected")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Plant · Connected").assertExists()
            val b = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            assertNotEquals(a.id, b.id)
            assertEquals("", b.publisher.draft.value.topic)
            assertEquals("plant/cmd", a.publisher.draft.value.topic)

            broker.connections.single().emit("plant/temp")
            waitUntil(timeoutMillis = 5_000) { a.uiBridge.revisions.value.status.processed == 1L }

            onNodeWithText("Open workspace…").performClick()
            onAllNodesWithText("Plant").onLast().performClick()
            waitForIdle()
            assertEquals(a.id, graph.workspaces.state.value.selected, "opening an open profile focuses its tab")
            assertEquals(2, graph.workspaces.state.value.descriptors.size)

            onNodeWithTag("close-workspace:${a.id.value}").performClick()
            onNodeWithText("Close this workspace and disconnect Plant and discard its draft?").assertExists()
            onNodeWithText("Cancel").performClick()
            waitForIdle()
            assertTrue(a.connections.state.value is ConnectionState.Connected, "cancelling keeps the connection")

            b.connections.connect(fleet)
            waitUntil(timeoutMillis = 5_000) { b.connections.state.value is ConnectionState.Connected }
            onNodeWithText("Disconnect").performClick()
            waitUntil(timeoutMillis = 5_000) { a.connections.state.value == ConnectionState.Disconnected }
            assertTrue(b.connections.state.value is ConnectionState.Connected, "Disconnect acts on the selected tab only")
            assertEquals(listOf(a.id, b.id), document.doc.workspaces!!.map { it.id }, "open tabs are kept for the next start")
        } finally {
            graph.shutdown()
        }
    }
}
