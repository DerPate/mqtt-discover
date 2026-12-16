package app.mqttdiscover.ui

import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Tokens
import kotlin.test.Test
import kotlin.test.assertEquals

class AppWindowTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `window shows the five agreed regions`() = runComposeUiTest {
        setContent {
            AppTheme {
                AppWindowContent(
                    topBar = { Text("top") },
                    subscriptions = { Text("subs") },
                    left = { Text("left") },
                    right = { Text("right") },
                    status = { Text("status") },
                )
            }
        }
        listOf("top", "subs", "left", "right", "status").forEach { onNodeWithText(it).assertIsDisplayed() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `a folded tree is a Topics rail that unfolds it`() = runComposeUiTest {
        var unfolded = 0
        setContent {
            AppTheme {
                AppWindowContent(
                    topBar = {},
                    subscriptions = {},
                    left = { Text("left") },
                    right = { Text("right") },
                    status = {},
                    treeFolded = true,
                    onUnfoldTree = { unfolded++ },
                )
            }
        }
        onNodeWithText("left").assertDoesNotExist()
        onNodeWithTag("splitter").assertDoesNotExist()
        onNodeWithTag("tree:rail").assertWidthIsEqualTo(26.dp)
        onNodeWithText("Topics").assertExists()
        onNodeWithText("right").assertIsDisplayed()
        onNodeWithTag("tree:rail").performClick()
        assertEquals(1, unfolded)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `an unfolded tree has its splitter`() = runComposeUiTest {
        setContent { AppTheme { AppWindowContent({}, {}, { Text("left") }, { Text("right") }, {}) } }
        onNodeWithTag("splitter").assertExists()
        onNodeWithTag("tree:rail").assertDoesNotExist()
    }

    @Test
    fun `tokens match the agreed mockup`() {
        assertEquals(Color(0xFF1E1F22), Tokens.bg)
        assertEquals(Color(0xFF3574F0), Tokens.accent)
        assertEquals(Color(0xFFE0B45A), Tokens.activity)
        assertEquals(Color(0xFFF75464), Tokens.err)
    }
}
