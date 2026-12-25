package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.SavedSettings
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Settings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.HangReport
import app.mqttdiscover.testing.SLOW_UI_JUNIT_TIMEOUT_SECONDS
import app.mqttdiscover.testing.SLOW_UI_TEST_TIMEOUT
import app.mqttdiscover.testing.holdClock
import app.mqttdiscover.testing.settle
import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.tour.TOUR_KEYS_TAG
import app.mqttdiscover.ui.tour.TourController
import app.mqttdiscover.workspace.OpenResult
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
// Below the tour tests' runComposeUiTest timeout, so a hang on the CI agent fails here with the stuck threads' stacks.
@Timeout(SLOW_UI_JUNIT_TIMEOUT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@ExtendWith(HangReport::class)
class WorkspaceHostUiTest {
    @TempDir
    lateinit var dir: Path

    private val plant = sampleProfile(id = "a", name = "Plant").copy(security = SecurityMode.NONE, clientId = "plant-client")
    private val fleet = sampleProfile(id = "b", name = "Fleet").copy(security = SecurityMode.NONE, clientId = "fleet-client")

    @Test
    fun `an open Clear retained dialog survives switching tabs`() = runComposeUiTest {
        val broker = FakeBroker()
        SettingsStore(dir.resolve("profiles.json")).save(Settings(profiles = listOf(plant, fleet), lastActiveProfileId = "a"))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            graph.workspaces.restore(graph.settings.settings)
            val screens = WorkspaceScreens()
            setContent { AppTheme { Box(Modifier.size(1_400.dp, 900.dp)) { WorkspaceHost(graph, 0.5f, {}, null, screens = screens) } } }
            val a = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            a.connections.connect(plant)
            waitUntil(timeoutMillis = 5_000) { a.connections.state.value is ConnectionState.Connected }
            broker.connections.single().emit("plant/temp")
            waitUntil(timeoutMillis = 5_000) { a.uiBridge.revisions.value.status.processed == 1L }

            screens.of(a).tree.clearRetained(setOf("plant/temp"))
            waitUntil(timeoutMillis = 5_000) { screens.of(a).tree.dialog != null }
            val b = (graph.workspaces.open("b") as OpenResult.Opened).runtime
            waitForIdle()
            assertEquals(b.id, graph.workspaces.state.value.selected)
            graph.workspaces.select(a.id)
            waitForIdle()

            assertNotNull(screens.of(a).tree.dialog, "the dialog is still open after coming back to the tab")
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `tabs keep their own connection and draft, and only the selected one is acted on`() = runComposeUiTest {
        val broker = FakeBroker()
        SettingsStore(dir.resolve("profiles.json")).save(Settings(profiles = listOf(plant, fleet), lastActiveProfileId = "a"))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            val document = graph.settings
            graph.workspaces.restore(document.settings)
            setContent { AppTheme { Box(Modifier.size(1_400.dp, 900.dp)) { WorkspaceHost(graph, 0.5f, {}, null) } } }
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
            assertEquals(listOf(a.id, b.id), document.settings.workspaces!!.map { it.id }, "open tabs are kept for the next start")
        } finally {
            graph.shutdown()
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.firstStart(
        graph: AppGraph,
        tour: TourController,
        requests: MutableList<ProfilesRequest>,
    ): SavedSettings {
        val document = graph.settings
        graph.workspaces.restore(document.settings)
        setContent {
            AppTheme {
                Box(Modifier.size(1_366.dp, 700.dp)) {
                    WorkspaceHost(graph, 0.5f, {}, null, tour, profilesDialog = { r, _, _ -> requests += r })
                }
            }
        }
        return document
    }

    @Test
    fun `first start shows the welcome card`() = runComposeUiTest {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        try {
            val requests = mutableListOf<ProfilesRequest>()
            firstStart(graph, TourController(), requests)
            onNodeWithText("Welcome to MQTT Discover").assertExists()
            onNodeWithText("Create a profile").performClick()
            onNodeWithText("Import profiles…").performClick()
            waitForIdle()
            assertEquals(listOf(ProfilesRequest.EDIT, ProfilesRequest.IMPORT), requests.distinct())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `no welcome card once a profile exists`() = runComposeUiTest {
        SettingsStore(
            dir.resolve("profiles.json"),
        ).save(Settings(profiles = listOf(plant), lastActiveProfileId = "a", workspaces = emptyList()))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        try {
            firstStart(graph, TourController(), mutableListOf())
            onNodeWithText("Welcome to MQTT Discover").assertDoesNotExist()
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `no welcome card when the profile file is broken`() = runComposeUiTest {
        dir.resolve("profiles.json").writeText("{ broken")
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        try {
            firstStart(graph, TourController(), mutableListOf())
            onNodeWithText("Welcome to MQTT Discover").assertDoesNotExist()
            onNodeWithText("Move the broken file aside and start with no profiles").assertExists()
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `tour from the welcome card runs on sample data and closes it`() = runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        val tour = TourController()
        try {
            val requests = mutableListOf<ProfilesRequest>()
            val document = firstStart(graph, tour, requests)
            holdClock()
            onNodeWithText("Take the tour").performClick()
            settle()
            waitUntil(timeoutMillis = 5_000) {
                onAllNodes(hasText("Tour · sample data", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Step 1 of 8").assertExists()
            val sample = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            waitUntil(timeoutMillis = 5_000) { sample.uiBridge.revisions.value.status.processed > 0 }
            assertTrue(
                document.settings.workspaces.orEmpty().none {
                    it.profileId == TourSample.PROFILE_ID
                },
                "the sample tab is never stored",
            )
            repeat(4) {
                onNodeWithText("Next").performClick()
                settle()
            }
            onNodeWithText("Step 5 of 8").assertExists()
            onNodeWithTag("columns:menu").assertExists()
            onNodeWithTag("columns:keep").assertDoesNotExist() // the sample stores nothing (D45)
            onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.Escape) }
            settle()
            waitUntil(timeoutMillis = 5_000) { graph.workspaces.state.value.descriptors.isEmpty() }
            onNodeWithText("Welcome to MQTT Discover").assertExists()
            assertTrue(requests.isEmpty())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `Create a profile on the last stop closes the sample and opens the profile dialog`() =
        runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
            val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
            val tour = TourController()
            try {
                val requests = mutableListOf<ProfilesRequest>()
                firstStart(graph, tour, requests)
                holdClock()
                onNodeWithText("Take the tour").performClick()
                settle()
                waitUntil(timeoutMillis = 5_000) { onAllNodes(hasText("Step 1 of 8")).fetchSemanticsNodes().isNotEmpty() }
                repeat(7) {
                    onNodeWithText("Next").performClick()
                    settle()
                }
                onNodeWithText("Create a profile").performClick()
                settle()
                waitUntil(timeoutMillis = 5_000) { graph.workspaces.state.value.descriptors.isEmpty() }
                waitForIdle()
                assertEquals(listOf(ProfilesRequest.EDIT), requests.distinct())
            } finally {
                graph.shutdown()
            }
        }
}
