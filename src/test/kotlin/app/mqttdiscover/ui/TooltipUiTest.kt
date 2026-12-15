package app.mqttdiscover.ui

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TooltipUiTest {
    @Test
    fun `hovering shows the full value`() = runComposeUiTest {
        setContent { AppTheme { Tooltip("broker.example.com:8883") { Text("broker.exa…", Modifier.testTag("short")) } } }
        onNodeWithText("broker.example.com:8883").assertDoesNotExist()
        onNodeWithTag("short").performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("broker.example.com:8883").assertExists()
    }
}
