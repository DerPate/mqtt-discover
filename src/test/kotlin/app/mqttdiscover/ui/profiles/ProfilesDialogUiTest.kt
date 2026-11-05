package app.mqttdiscover.ui.profiles

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProfilesDialogUiTest {
    @Test
    fun `password prompt shows wrong-password error and stays open`() = runComposeUiTest {
        var cancelled = false
        var submitted: String? = null
        setContent {
            AppTheme {
                PasswordPromptContent(
                    fileName = "prod-eu-client.pfx",
                    profileName = "prod-eu",
                    error = "Wrong password. The bundle could not be opened.",
                    onSubmit = { submitted = String(it) },
                    onCancel = { cancelled = true },
                )
            }
        }
        onNodeWithText("Password for prod-eu-client.pfx").assertIsDisplayed()
        onNodeWithText("Needed to connect to prod-eu. It is kept in memory until the app closes and is never saved.").assertIsDisplayed()
        onNodeWithText("Wrong password. The bundle could not be opened.").assertIsDisplayed()
        onNodeWithText("Unlock and connect").performClick()
        onNodeWithText("Enter the bundle password.").assertIsDisplayed()
        assertEquals(null, submitted)
        onNodeWithTag("password").performTextInput("s3cret")
        onNodeWithText("Unlock and connect").performClick()
        assertEquals("s3cret", submitted)
        onNodeWithText("Cancel").performClick()
        assertTrue(cancelled)
    }

    @Test
    fun `profile dialog shows the agreed sections, hints and footer`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent {
            AppTheme {
                ProfilesDialogContent(state, configFile = Path("/home/u/.config/mqtt-discover/profiles.json"), onPickFile = {
                    null
                }, onCancel = {}, onSave = {})
            }
        }
        listOf(
            "Connection", "Server trust", "Client certificate (mTLS)", "Subscriptions",
            "Used as chosen; the connection never falls back to another version.",
            "The broker's certificate and host name are always verified.",
            "Only file paths are saved. Keys and passwords stay in their files and are asked for each session.",
            "Subscribed automatically after each connect.",
            "Saved to /home/u/.config/mqtt-discover/profiles.json. No messages, passwords, or keys are stored.",
        ).forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Delete").performClick()
        onNodeWithText("This is the active profile. Switch to another profile before deleting it.").assertExists()
    }

    @Test
    fun `security choice shows only the sections that apply`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent {
            AppTheme { ProfilesDialogContent(state, Path("/p.json"), onPickFile = { null }, onCancel = {}, onSave = {}) }
        }
        onNodeWithText("○ None").performClick()
        onNodeWithText("Server trust").assertDoesNotExist()
        onNodeWithText("Client certificate (mTLS)").assertDoesNotExist()
        onNodeWithText("Unencrypted: anyone on the network can read the traffic.").assertExists()
        onNodeWithText("○ TLS").performClick()
        onNodeWithText("Server trust").assertExists()
        onNodeWithText("Client certificate (mTLS)").assertDoesNotExist()
        onNodeWithText("Username (optional)").assertExists()
    }

    @Test
    fun `websocket shows a path field`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent {
            AppTheme { ProfilesDialogContent(state, Path("/p.json"), onPickFile = { null }, onCancel = {}, onSave = {}) }
        }
        onNodeWithText("Path").assertDoesNotExist()
        onNodeWithText("○ WebSocket").performClick()
        onNodeWithText("Path").assertExists()
        onNodeWithText("/mqtt").assertExists()
        assertEquals(8443, state.selected.port)
    }
}
