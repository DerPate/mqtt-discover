package app.mqttdiscover.ui.connection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.mqtt.ConnectError
import app.mqttdiscover.mqtt.ConnectionState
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
}
