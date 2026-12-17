package app.mqttdiscover.ui.tour

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.HangReport
import app.mqttdiscover.testing.SLOW_UI_JUNIT_TIMEOUT_SECONDS
import app.mqttdiscover.testing.SLOW_UI_TEST_TIMEOUT
import app.mqttdiscover.testing.holdClock
import app.mqttdiscover.testing.settle
import app.mqttdiscover.ui.AppDocument
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.workspace.WorkspaceHost
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalTestApi::class)
// Below the tour tests' runComposeUiTest timeout, so a hang on the CI agent fails here with the stuck threads' stacks.
@Timeout(SLOW_UI_JUNIT_TIMEOUT_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@ExtendWith(HangReport::class)
class TourInAppUiTest {
    @TempDir
    lateinit var dir: Path

    private val plant = sampleProfile(id = "a", name = "Plant").copy(security = SecurityMode.NONE, clientId = "plant-client")

    @Test
    fun `tour from About visits Inspect and Publish and returns to the open tab`() = runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        val tour = TourController()
        try {
            graph.profileStore.save(ProfilesDocument(profiles = listOf(plant), lastActiveProfileId = "a"))
            val document = AppDocument(graph.profileStore.load())
            graph.workspaces.restore(document.doc)
            setContent { AppTheme { Box(Modifier.size(1_366.dp, 700.dp)) { WorkspaceHost(graph, document, 0.5f, {}, null, tour) } } }
            val a = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            a.connections.connect(plant)
            waitUntil(timeoutMillis = 5_000) { a.connections.state.value is ConnectionState.Connected }
            onNodeWithText("Publish").performClick()
            a.publisher.edit { it.copy(topic = "plant/cmd") }
            waitForIdle()

            holdClock()
            runOnIdle { tour.start(TourOrigin.ABOUT) }
            settle()
            repeat(4) {
                onNodeWithText("Next").performClick()
                settle()
            }
            onNodeWithText("Step 5 of 8").assertExists()
            onNode(hasText("Tree columns") and hasAnyAncestor(hasTestTag("tour-card"))).assertExists()
            onNodeWithTag("columns:menu").assertExists()
            onNodeWithTag("columns:keep").assertExists()
            onNodeWithText("Next").performClick()
            settle()
            onNodeWithTag("columns:menu").assertDoesNotExist()
            onNodeWithText("Step 6 of 8").assertExists()
            onNodeWithText("Find in payload", substring = true).assertDoesNotExist()
            onNodeWithText("Select a topic in the tree to inspect its latest message.").assertExists()
            onNodeWithText("Next").performClick()
            settle()
            onNodeWithText("Step 7 of 8").assertExists()
            onNodeWithText("plant/cmd").assertExists()
            onNodeWithText("Next").performClick()
            settle()
            onNodeWithText("Done").performClick()
            settle()
            waitForIdle()

            onNodeWithText("plant/cmd").assertExists()
            assertEquals("plant/cmd", a.publisher.draft.value.topic)
            assertIs<ConnectionState.Connected>(a.connections.state.value)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `keys during the tour never reach the controls underneath`() = runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        val tour = TourController()
        try {
            graph.profileStore.save(ProfilesDocument(profiles = listOf(plant), lastActiveProfileId = "a"))
            val document = AppDocument(graph.profileStore.load())
            graph.workspaces.restore(document.doc)
            setContent { AppTheme { Box(Modifier.size(1_366.dp, 700.dp)) { WorkspaceHost(graph, document, 0.5f, {}, null, tour) } } }
            val a = graph.workspaces.get(graph.workspaces.state.value.selected!!)!!
            a.connections.connect(plant)
            waitUntil(timeoutMillis = 5_000) { a.connections.state.value is ConnectionState.Connected }
            val subscriptions = a.subscriptions.subscriptions.value.map { it.spec }
            holdClock()
            runOnIdle { tour.start(TourOrigin.ABOUT) }
            settle()
            repeat(6) {
                onNodeWithText("Next").performClick()
                settle()
            }
            onNodeWithText("Step 7 of 8").assertExists()
            onNodeWithTag(TOUR_KEYS_TAG).assertIsFocused()
            onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.Tab) }
            onNodeWithTag(TOUR_KEYS_TAG).assertIsFocused()
            onNodeWithTag(TOUR_KEYS_TAG).performKeyInput {
                repeat(40) {
                    pressKey(Key.Tab)
                    pressKey(Key.X)
                    pressKey(Key.Spacebar)
                    pressKey(Key.Enter)
                }
            }
            waitForIdle()
            runOnIdle {
                assertEquals("", a.publisher.draft.value.topic)
                assertEquals(subscriptions, a.subscriptions.subscriptions.value.map { it.spec })
                assertIs<ConnectionState.Connected>(a.connections.state.value)
                assertEquals(TourStop.PUBLISH, tour.step)
            }
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `the columns stop leaves the keys with the tour and Esc closes tour and menu`() =
        runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
            val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
            val tour = TourController()
            try {
                graph.profileStore.save(ProfilesDocument(profiles = listOf(plant), lastActiveProfileId = "a"))
                val document = AppDocument(graph.profileStore.load())
                graph.workspaces.restore(document.doc)
                setContent { AppTheme { Box(Modifier.size(1_366.dp, 700.dp)) { WorkspaceHost(graph, document, 0.5f, {}, null, tour) } } }
                holdClock()
                runOnIdle { tour.start(TourOrigin.ABOUT) }
                settle()
                repeat(4) {
                    onNodeWithText("Next").performClick()
                    settle()
                }
                onNodeWithTag("columns:menu").assertExists()
                onNodeWithTag(TOUR_KEYS_TAG).assertIsFocused()
                onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.DirectionLeft) }
                settle()
                runOnIdle { assertEquals(TourStop.TREE, tour.step) }
                onNodeWithTag("columns:menu").assertDoesNotExist()
                onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.DirectionRight) }
                settle()
                onNodeWithTag("columns:menu").assertExists()
                onNodeWithTag(TOUR_KEYS_TAG).performKeyInput { pressKey(Key.Escape) }
                settle()
                runOnIdle { assertEquals(null, tour.step) }
                onNodeWithTag("columns:menu").assertDoesNotExist()
            } finally {
                graph.shutdown()
            }
        }

    @Test
    fun `every stop has a target in the main window`() = runComposeUiTest(testTimeout = SLOW_UI_TEST_TIMEOUT) {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())
        val tour = TourController()
        try {
            graph.profileStore.save(ProfilesDocument(profiles = listOf(plant), lastActiveProfileId = "a"))
            val document = AppDocument(graph.profileStore.load())
            graph.workspaces.restore(document.doc)
            setContent { AppTheme { Box(Modifier.size(1_366.dp, 700.dp)) { WorkspaceHost(graph, document, 0.5f, {}, null, tour) } } }
            holdClock()
            runOnIdle { tour.start(TourOrigin.ABOUT) }
            settle()
            for ((i, stop) in TourStop.entries.withIndex()) {
                onNodeWithText("Step ${i + 1} of 8").assertExists()
                onNode(hasText(stop.title) and hasAnyAncestor(hasTestTag("tour-card"))).assertExists()
                if (i < TourStop.entries.lastIndex) {
                    onNodeWithText("Next").performClick()
                    settle()
                }
            }
            runOnIdle { assertEquals(TourStop.STATUS, tour.step, "no stop was passed over for a missing target") }
        } finally {
            graph.shutdown()
        }
    }
}
