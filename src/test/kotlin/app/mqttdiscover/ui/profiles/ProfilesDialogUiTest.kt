package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.WillOptions
import app.mqttdiscover.profiles.WillProperties
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.tls.TlsMaterialLoader
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ProfilesDialogUiTest {
    private val configFile = Path("/home/u/.config/mqtt-discover/profiles.json")

    @Test
    fun `advanced settings expose the saved protocol fields`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent { AppTheme { ProfilesDialogContent(state, configFile, { null }, {}, {}) } }
        onNodeWithText("Advanced").performClick()
        onNodeWithText("Connection settings").assertExists()
        listOf(
            "Keepalive (s)",
            "Connection timeout (s)",
            "Automatic reconnect",
            "Attempts",
            "Initial delay (s)",
            "Maximum delay (s)",
            "Clean start",
            "Session expiry (s)",
        ).forEach { onNodeWithText(it, substring = true).assertExists() }
        onNodeWithText("Clean session", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Last Will settings, and switching to MQTT 3_1_1 asks before removing MQTT 5 Will fields`() = runComposeUiTest {
        val withWill = sampleProfile().copy(
            will = WillOptions(enabled = true, topic = "a/status", properties = WillProperties(delaySeconds = 5)),
        )
        val state = ProfilesDialogState(listOf(withWill), "1", TlsMaterialLoader())
        setContent { AppTheme { ProfilesDialogContent(state, configFile, { null }, {}, {}) } }
        onNodeWithText("Advanced").performClick()
        listOf(
            "Enable Last Will",
            "Will topic",
            "Will payload",
            "Retain Will",
            "Will delay (s)",
            "Message expiry (s)",
            "Correlation data (Base64)",
        )
            .forEach { onNodeWithText(it, substring = true).assertExists() }

        onNodeWithText("General").performClick()
        onNodeWithText("MQTT 3.1.1", substring = true).performScrollTo().performClick()
        onNodeWithText("Switch to MQTT 3.1.1 and remove MQTT 5 Will properties and delay?").assertExists()
        onNodeWithText("Keep MQTT 5").performClick()
        assertEquals(MqttVersion.V5, state.selected.version)
        assertEquals(5L, state.selected.will.properties.delaySeconds)

        onNodeWithText("MQTT 3.1.1", substring = true).performScrollTo().performClick()
        onNodeWithText("Switch and remove").performClick()
        waitForIdle()
        assertEquals(MqttVersion.V3_1_1, state.selected.version)
        assertTrue(state.selected.will.properties.isEmpty)
        assertEquals("a/status", state.selected.will.topic, "the Will itself stays")
    }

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
    fun `profile dialog shows the agreed tabs, sections, hints and footer`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent {
            AppTheme {
                ProfilesDialogContent(state, configFile = configFile, onPickFile = {
                    null
                }, onCancel = {}, onSave = {})
            }
        }
        val tabs = mapOf(
            "General" to listOf("Connection", "Username (optional)", "Used as chosen; the connection never falls back to another version."),
            "Security" to listOf(
                "Server trust",
                "Client certificate (mTLS)",
                "The broker's certificate and host name are always verified.",
                "Only file paths are saved. Keys and passwords stay in their files and are asked for each session.",
            ),
            "Subscriptions" to listOf("Add filter", "Subscribed automatically after each connect."),
            "Advanced" to listOf("Connection settings", "Last Will"),
        )
        for ((tab, texts) in tabs) {
            onNodeWithText(tab).performClick()
            texts.forEach { onNodeWithText(it).assertExists() }
            tabs.filterKeys { it != tab }.values.flatten().filter { it !in texts }
                .forEach { onNodeWithText(it).assertDoesNotExist() }
        }
        onNodeWithText("Saved to $configFile. No messages, passwords, or keys are stored.").assertExists()
        onNodeWithText("Delete").performClick()
        onNodeWithText("This is the active profile. Switch to another profile before deleting it.").assertExists()
    }

    @Test
    fun `security choice shows only the sections that apply`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader())
        setContent {
            AppTheme { ProfilesDialogContent(state, Path("/p.json"), onPickFile = { null }, onCancel = {}, onSave = {}) }
        }
        onNodeWithText("Security").performClick()
        onNodeWithText("○ None").performClick()
        onNodeWithText("Server trust").assertDoesNotExist()
        onNodeWithText("Client certificate (mTLS)").assertDoesNotExist()
        onNodeWithText("Unencrypted: anyone on the network can read the traffic.").assertExists()
        onNodeWithText("○ TLS").performClick()
        onNodeWithText("Server trust").assertExists()
        onNodeWithText("Client certificate (mTLS)").assertDoesNotExist()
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

    @Test
    fun `list buttons form an even grid and the active profile is a marker, not text`() = runComposeUiTest {
        val long = sampleProfile(id = "2", name = "eu_prod_with_a_rather_long_profile_name")
            .copy(host = "eu-mqtt.cloud4machine-production.example.com")
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 760.dp)) {
                    ProfilesDialogContent(ProfilesDialogState(listOf(sampleProfile(), long), "1", TlsMaterialLoader()), configFile, {
                        null
                    }, {}, {})
                }
            }
        }
        val rows = listOf(listOf("New", "Duplicate", "Delete"), listOf("Import…", "Export…"))
        val widths = rows.map { row -> row.map { onNodeWithText(it).assertIsDisplayed().getBoundsInRoot().let { b -> b.right - b.left } } }
        val heights = rows.flatten().map { onNodeWithText(it).getBoundsInRoot().let { b -> b.bottom - b.top } }
        widths.forEach { row -> assertTrue(row.maxOrNull()!! - row.minOrNull()!! <= 1.dp, "uneven buttons: $row") }
        assertTrue(heights.all { it == heights.first() }, "a button label wraps: $heights")
        val edges = rows.map { row ->
            onNodeWithText(row.first()).getBoundsInRoot().left to
                onNodeWithText(row.last()).getBoundsInRoot().right
        }
        assertEquals(edges[0], edges[1], "both rows span the same width")

        onNodeWithText("prod-eu · active").assertDoesNotExist()
        onNodeWithContentDescription("active").assertExists()
        val hostHeight = onNodeWithText("eu-mqtt.cloud4machine-production.example.com:8883").getBoundsInRoot().let { it.bottom - it.top }
        val shortHeight = onNodeWithText("mqtt.prod-eu.internal:8883").getBoundsInRoot().let { it.bottom - it.top }
        assertEquals(shortHeight, hostHeight, "a long host stays on one line")
    }

    @Test
    fun `a failed save opens the tab with the problem and marks it`() = runComposeUiTest {
        val state = ProfilesDialogState(listOf(sampleProfile().copy(host = "")), "1", TlsMaterialLoader())
        setContent { AppTheme { ProfilesDialogContent(state, configFile, { null }, {}, {}) } }
        onNodeWithContentDescription("has an error").assertDoesNotExist()
        onNodeWithText("Subscriptions").performClick()
        onNodeWithText("Save").performClick()
        onNodeWithText("Enter the broker host.").assertExists()
        onNodeWithText("Broker host").assertExists()
        onNodeWithContentDescription("has an error").assertExists()
    }

    @Test
    fun `footer buttons stay visible next to a long configuration path`() = runComposeUiTest {
        val longPath = Path("C:/Users/someone/git/mqtt-discover/build/loadtest/normal-20261107-132820/config/mqtt-discover/profiles.json")
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 760.dp)) {
                    ProfilesDialogContent(
                        ProfilesDialogState(listOf(sampleProfile()), "1", TlsMaterialLoader()),
                        configFile = longPath,
                        onPickFile = { null },
                        onCancel = {},
                        onSave = {},
                    )
                }
            }
        }
        listOf("Cancel", "Save").forEach { label ->
            val bounds = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue(bounds.right - bounds.left > 30.dp, "$label is squeezed to ${bounds.right - bounds.left}")
            assertTrue(bounds.bottom - bounds.top < 40.dp, "$label wraps to ${bounds.bottom - bounds.top}")
        }
    }
}
