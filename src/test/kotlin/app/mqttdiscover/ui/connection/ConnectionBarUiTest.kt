package app.mqttdiscover.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectError
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.LiveConnectionInfo
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.tls.TlsError
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.io.path.Path
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ConnectionBarUiTest {
    @Test
    fun `long error keeps Connect and Edit profiles visible`() = runComposeUiTest {
        val error = ConnectionState.Error(
            "1",
            ConnectError.Tls(TlsError.FileMissing(Path("C:/Users/Jürgen Ö/certs/some/deeply/nested/folder/structure/prod-eu-client.pfx"))),
        )
        setContent {
            AppTheme {
                Box(Modifier.width(1100.dp)) {
                    ConnectionBar(listOf(sampleProfile()), sampleProfile(), error, {}, {}, {}, {}, {})
                }
            }
        }
        onNodeWithText("Connect").assertIsDisplayed()
        onNodeWithText("Edit profiles…").assertIsDisplayed()
        onNodeWithContentDescription("About MQTT Discover").assertIsDisplayed()
    }

    @Test
    fun `the info button opens About`() = runComposeUiTest {
        var about = 0
        setContent {
            AppTheme {
                ConnectionBar(listOf(sampleProfile()), sampleProfile(), ConnectionState.Disconnected, {}, {}, {}, {}, onAbout = { about++ })
            }
        }
        onNodeWithContentDescription("About MQTT Discover").performClick()
        kotlin.test.assertEquals(1, about)
    }

    @Test
    fun `unencrypted remote connection reads Connected (unencrypted)`() = runComposeUiTest {
        val p = sampleProfile().copy(host = "lab.internal", port = 8080, transport = Transport.WebSocket(), security = SecurityMode.NONE)
        val state = ConnectionState.Connected("1", MqttVersion.V5, BrokerCapabilities(null, null, null), unencryptedRemote = true)
        setContent { AppTheme { ConnectionBar(listOf(p), p, state, {}, {}, {}, {}, {}) } }
        onNodeWithText("Connected (unencrypted)").assertIsDisplayed()
        onNodeWithText("ws://lab.internal:8080/mqtt").assertIsDisplayed()
        onNodeWithText("No TLS").assertIsDisplayed()
    }

    @Test
    fun `the state label follows the live connection, not an edited profile`() = runComposeUiTest {
        val editedToTls = sampleProfile().copy(host = "localhost", security = SecurityMode.TLS)
        val state = ConnectionState.Connected("1", MqttVersion.V5, BrokerCapabilities(null, null, null), unencryptedRemote = true)
        setContent { AppTheme { ConnectionBar(listOf(editedToTls), editedToTls, state, {}, {}, {}, {}, {}) } }
        onNodeWithText("Connected (unencrypted)").assertIsDisplayed()
    }

    @Test
    fun `while connected the bar shows the established endpoint, not saved edits`() = runComposeUiTest {
        val live = sampleProfile()
        val edited = live.copy(host = "b.example", port = 1883, version = MqttVersion.V3_1_1, security = SecurityMode.NONE)
        val state = ConnectionState.Connected(
            "1",
            MqttVersion.V5,
            BrokerCapabilities(null, null, null),
            live = LiveConnectionInfo.of(live, MqttVersion.V5),
        )
        setContent { AppTheme { ConnectionBar(listOf(edited), edited, state, {}, {}, {}, {}, {}) } }
        onNodeWithText("mqtt.prod-eu.internal:8883").assertIsDisplayed()
        onNodeWithText("MQTT 5").assertIsDisplayed()
        onNodeWithText("b.example:1883").assertDoesNotExist()
        onNodeWithText("No TLS").assertDoesNotExist()
    }

    @Test
    fun `disconnected the bar shows the saved profile`() = runComposeUiTest {
        val edited = sampleProfile().copy(host = "b.example", port = 1883)
        setContent { AppTheme { ConnectionBar(listOf(edited), edited, ConnectionState.Disconnected, {}, {}, {}, {}, {}) } }
        onNodeWithText("b.example:1883").assertIsDisplayed()
    }

    @Test
    fun `below 1440 dp the brand goes and the security chip is short`() = runDesktopComposeUiTest(width = 1600, height = 60) {
        setContent {
            AppTheme {
                Box(Modifier.width(1366.dp)) {
                    ConnectionBar(listOf(sampleProfile()), sampleProfile(), ConnectionState.Disconnected, {}, {}, {}, {}, {})
                }
            }
        }
        onNodeWithText("MQTT Discover").assertDoesNotExist()
        onNodeWithText("mTLS").assertIsDisplayed()
        onNodeWithText("mTLS · prod-eu-client.pfx (alias explorer)").assertDoesNotExist()
        onNodeWithText("mqtt.prod-eu.internal:8883").assertIsDisplayed()
        onNodeWithText("Connect").assertIsDisplayed()
        onNodeWithText("Edit profiles…").assertIsDisplayed()
        onNodeWithContentDescription("About MQTT Discover").assertIsDisplayed()
    }

    @Test
    fun `from 1440 dp the brand and the full security label are shown`() = runDesktopComposeUiTest(width = 1600, height = 60) {
        setContent {
            AppTheme {
                Box(Modifier.width(1500.dp)) {
                    ConnectionBar(listOf(sampleProfile()), sampleProfile(), ConnectionState.Disconnected, {}, {}, {}, {}, {})
                }
            }
        }
        onNodeWithText("MQTT Discover").assertIsDisplayed()
        onNodeWithText("mTLS · prod-eu-client.pfx (alias explorer)").assertIsDisplayed()
    }

    @Test
    fun `at 960 dp the reconnect countdown is shown whole and the address gives way`() = runDesktopComposeUiTest(width = 960, height = 60) {
        val state = ConnectionState.Reconnecting("1", 12, 30_000)
        val p = sampleProfile().copy(host = "mqtt-broker.production.eu-central-1.example-company.internal")
        setContent { AppTheme { ConnectionBar(listOf(p), p, state, {}, {}, {}, {}, {}, onPickTheme = {}) } }
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        onNodeWithText("Reconnecting (attempt 12, next in 30 s)").assertIsDisplayed().fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val r = results.single()
        kotlin.test.assertTrue(
            r.size.width >= kotlin.math.floor(r.multiParagraph.intrinsics.maxIntrinsicWidth),
            "state cut: ${r.size.width}",
        )
        onNodeWithText("Disconnect").assertIsDisplayed()
        onNodeWithContentDescription("Settings").assertIsDisplayed()
        onNodeWithContentDescription("About MQTT Discover").assertIsDisplayed()
        onNodeWithText("Edit profiles…").assertIsDisplayed()
    }
}
