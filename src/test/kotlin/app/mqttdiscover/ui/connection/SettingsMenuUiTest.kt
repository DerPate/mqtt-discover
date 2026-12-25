package app.mqttdiscover.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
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
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.workspace.WorkspaceHost
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SettingsMenuUiTest {
    @TempDir
    lateinit var dir: Path

    @AfterTest
    fun reset() {
        Tokens.theme = Theme.DEFAULT_DARK
    }

    private fun ComposeUiTest.openMenu() {
        setContent {
            AppTheme {
                Box(Modifier.size(1_200.dp, 400.dp)) {
                    ConnectionBar(emptyList(), null, ConnectionState.Disconnected, {}, {}, {}, {}, {}, onPickTheme = { Tokens.theme = it })
                }
            }
        }
        onNodeWithTag("settings:menu").assertDoesNotExist()
        onNodeWithContentDescription("Settings").performClick()
    }

    @Test
    fun `the menu lists the themes with the current one selected`() = runComposeUiTest {
        openMenu()
        onNodeWithText("Theme").assertExists()
        val labels = listOf("Default dark", "Catppuccin Latte", "Catppuccin Frappé", "Catppuccin Macchiato", "Catppuccin Mocha")
        assertEquals(labels, Theme.entries.map { it.label })
        onNodeWithTag("settings:theme:DEFAULT_DARK").assertIsSelected()
        Theme.entries.drop(1).forEach { onNodeWithTag("settings:theme:${it.name}").assertIsNotSelected() }
    }

    @Test
    fun `picking a theme applies it and leaves the menu open`() = runComposeUiTest {
        openMenu()
        onNodeWithText("Catppuccin Latte").performClick()
        assertEquals(Theme.LATTE, Tokens.theme)
        onNodeWithTag("settings:theme:LATTE").assertIsSelected()
        onNodeWithTag("settings:theme:DEFAULT_DARK").assertIsNotSelected()
    }

    @Test
    fun `the arrow keys move through the themes, Enter picks and Esc closes`() = runComposeUiTest {
        openMenu()
        onNodeWithTag("settings:theme:DEFAULT_DARK").assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag("settings:theme:LATTE").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        assertEquals(Theme.LATTE, Tokens.theme)
        onNodeWithTag("settings:theme:LATTE").performKeyInput { pressKey(Key.DirectionUp) }
        onNodeWithTag("settings:theme:DEFAULT_DARK").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag("settings:menu").assertDoesNotExist()
    }

    @Test
    fun `on first start the theme can be picked and is saved`() = runComposeUiTest {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val document = graph.settings
            setContent { AppTheme { Box(Modifier.size(1_200.dp, 800.dp)) { WorkspaceHost(graph, 0.5f, {}, null) } } }
            onNodeWithContentDescription("Settings").performClick()
            onNodeWithText("Catppuccin Mocha").performClick()
            assertEquals(Theme.MOCHA, Tokens.theme)
            assertEquals(Theme.MOCHA.id, SavedSettings(SettingsStore(dir.resolve("profiles.json"))).settings.theme)
            onNodeWithText("Welcome to MQTT Discover").assertExists()
        } finally {
            graph.shutdown()
        }
    }
}
