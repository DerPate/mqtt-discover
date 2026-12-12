package app.mqttdiscover.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Tokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class AppCheckboxTest {
    @Test
    fun `a standalone box toggles on click`() = runComposeUiTest {
        var checked by mutableStateOf(false)
        setContent { AppTheme { AppCheckbox(checked, { checked = it }) } }

        val box = onNode(isToggleable())
        box.assertIsOff()
        box.performClick()
        box.assertIsOn()
        box.performClick()
        box.assertIsOff()
    }

    @Test
    fun `a disabled box does not toggle`() = runComposeUiTest {
        var checked by mutableStateOf(false)
        setContent { AppTheme { AppCheckbox(checked, { checked = it }, enabled = false) } }

        val box = onNode(isToggleable())
        box.assertIsNotEnabled()
        box.performClick()
        box.assertIsOff()
        assertFalse(checked)
    }

    @Test
    fun `without a click handler the box takes the size of its style`() = runComposeUiTest {
        setContent {
            AppTheme {
                AppCheckbox(false, null, Modifier.testTag("default"))
                AppCheckbox(false, null, Modifier.testTag("large"), style = AppCheckboxStyle(size = 22.dp))
            }
        }

        onNodeWithTag("default").assertWidthIsEqualTo(16.dp).assertHeightIsEqualTo(16.dp)
        onNodeWithTag("large").assertWidthIsEqualTo(22.dp).assertHeightIsEqualTo(22.dp)
    }

    @Test
    fun `the box fills with the accent when checked and with the field background when not`() = runComposeUiTest {
        var checked by mutableStateOf(false)
        setContent { AppTheme { AppCheckbox(checked, null, Modifier.testTag("box")) } }

        assertEquals(Tokens.bg, fillColor())
        checked = true
        assertEquals(Tokens.accent, fillColor())
    }

    /** A point inside the border, clear of the rounded corners and the checkmark. */
    private fun androidx.compose.ui.test.ComposeUiTest.fillColor(): Color {
        val pixels = onNodeWithTag("box").captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 4]
    }
}
