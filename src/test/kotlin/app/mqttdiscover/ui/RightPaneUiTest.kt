package app.mqttdiscover.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RightPaneUiTest {
    @Test
    fun `both tabs are visible side by side and switch content`() = runComposeUiTest {
        var tab by mutableStateOf(RightTab.INSPECT)
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 600.dp)) {
                    RightPane(tab, { tab = it }, inspect = { Text("inspect body") }, publish = { Text("publish body") })
                }
            }
        }
        val inspect = onNodeWithText("Inspect").getBoundsInRoot()
        val publish = onNodeWithText("Publish").getBoundsInRoot()
        assertTrue(publish.left >= inspect.right && publish.right - publish.left > 30.dp, "publish tab bounds $publish, inspect $inspect")
        assertTrue(publish.top == inspect.top, "tabs not on one line: $publish vs $inspect")
        onNodeWithText("Publish").performClick()
        onNodeWithText("publish body").assertExists()
    }
}
