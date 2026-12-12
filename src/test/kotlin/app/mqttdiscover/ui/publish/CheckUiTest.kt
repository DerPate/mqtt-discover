package app.mqttdiscover.ui.publish

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CheckUiTest {
    @Test
    fun `a click on the label toggles the box and nothing moves`() = runComposeUiTest {
        var checked by mutableStateOf(false)
        setContent { AppTheme { Check("Retain", checked) { checked = it } } }

        val row = onNode(isToggleable())
        val label = onNodeWithText("Retain", useUnmergedTree = true)
        row.assertIsOff()
        label.assertTextEquals("Retain")
        val rowBefore = row.getBoundsInRoot()
        val labelBefore = label.getBoundsInRoot()

        label.performClick()

        row.assertIsOn()
        assertEquals(rowBefore, row.getBoundsInRoot())
        assertEquals(labelBefore, label.getBoundsInRoot())

        label.performClick()

        row.assertIsOff()
        assertEquals(rowBefore, row.getBoundsInRoot())
        assertEquals(labelBefore, label.getBoundsInRoot())
    }
}
