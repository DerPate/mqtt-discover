package app.mqttdiscover.ui.tree

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ClearRetainedDialogUiTest {
    private fun androidx.compose.ui.test.ComposeUiTest.dialog(
        topics: List<String>,
        below: Int = 0,
        current: Boolean = true,
        onConfirm: () -> Unit = {},
        onCancel: () -> Unit = {},
    ) = setContent { AppTheme { ClearRetainedDialogContent(topics, below, "prod-eu", current, onConfirm, onCancel) } }

    @Test
    fun `count environment and warning`() = runComposeUiTest {
        dialog(listOf("a", "a/b", "a/c"), below = 2)
        onNodeWithText("Send an empty retained message to 3 topics on prod-eu.").assertExists()
        onNodeWithText("Includes 2 topics below the selected nodes.").assertExists()
        onNodeWithText(
            "Only topics shown in the tree are cleared. Retained messages on topics this client has not received stay on the broker.",
        ).assertExists()
    }

    @Test
    fun `no warning without topics below and singular wording`() = runComposeUiTest {
        dialog(listOf("a"))
        onNodeWithText("Send an empty retained message to 1 topic on prod-eu.").assertExists()
        onNodeWithText("Includes", substring = true).assertDoesNotExist()
    }

    @Test
    fun `lists the first 10 topics then the rest as a count`() = runComposeUiTest {
        dialog((1..12).map { "t/$it" })
        onNodeWithText("t/10").assertExists()
        onNodeWithText("t/11").assertDoesNotExist()
        onNodeWithText("… and 2 more").assertExists()
    }

    @Test
    fun `confirm and cancel`() = runComposeUiTest {
        var confirmed = 0
        var cancelled = 0
        dialog(listOf("a"), onConfirm = { confirmed++ }, onCancel = { cancelled++ })
        onNodeWithTag("clear:confirm").assertIsEnabled().performClick()
        onNodeWithTag("clear:cancel").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, cancelled)
    }

    @Test
    fun `stale connection disables confirm`() = runComposeUiTest {
        var confirmed = 0
        dialog(listOf("a"), current = false, onConfirm = { confirmed++ })
        onNodeWithText("The connection changed. Close and select again.").assertExists()
        onNodeWithTag("clear:confirm").assertIsNotEnabled().performClick()
        assertEquals(0, confirmed)
    }

    @Test
    fun `escape cancels`() = runComposeUiTest {
        var cancelled = 0
        dialog(listOf("a"), onCancel = { cancelled++ })
        onNodeWithTag("clear:dialog").performKeyInput { pressKey(Key.Escape) }
        assertEquals(1, cancelled)
    }
}
