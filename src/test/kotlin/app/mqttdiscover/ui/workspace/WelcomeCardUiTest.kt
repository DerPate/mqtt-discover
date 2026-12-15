package app.mqttdiscover.ui.workspace

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class WelcomeCardUiTest {
    @Test
    fun `shows both choices and the import link`() = runComposeUiTest {
        val clicks = mutableListOf<String>()
        setContent { AppTheme { WelcomeCard({ clicks += "create" }, { clicks += "tour" }, { clicks += "import" }) } }
        onNodeWithText("Welcome to MQTT Discover").assertExists()
        onNodeWithText(
            "Browse the topics on a HiveMQ broker, inspect and compare payloads, and publish test messages. " +
                "Start with a profile for your broker, or look around first.",
        ).assertExists()
        onNodeWithText("Broker address, protocol and security. CA and client certificates are checked as you pick them.").assertExists()
        onNodeWithText("Seven stops through the main window, on sample data. Nothing connects to a broker.").assertExists()
        onNodeWithText("Have a profiles file from a colleague?", substring = true).assertExists()
        onNodeWithText("The tour stays available in About (ⓘ).", substring = true).assertExists()
        onNodeWithText("Create a profile").performClick()
        onNodeWithText("Take the tour").performClick()
        onNodeWithText("Import profiles…").performClick()
        assertEquals(listOf("create", "tour", "import"), clicks)
    }
}
