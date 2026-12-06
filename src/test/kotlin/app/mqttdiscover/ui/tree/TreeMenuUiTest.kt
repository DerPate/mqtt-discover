package app.mqttdiscover.ui.tree

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.Generation
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TreeMenuUiTest {
    private val rows = listOf("a", "b", "c", "d").map { RowSummary(it, it, 1, false, false, 0, 1, 0, PreviewText.Text("x")) }
    private val revision = UiRevision(Generation(1), 1, rows, 4, 4, true, StatusCounters.ZERO, null, 0)

    private class Calls {
        var anchor: String? = null
        var clears = 0
        var copies = 0
    }

    private fun androidx.compose.ui.test.ComposeUiTest.tree(selection: TreeSelection, canClear: Boolean = true): Calls {
        val calls = Calls()
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(
                        revision,
                        selection.anchor,
                        0,
                        { _, _ -> },
                        { calls.anchor = it },
                        {},
                        {},
                        TreeMenu(selection, canClear, { calls.clears++ }, { calls.copies++ }),
                    )
                }
            }
        }
        return calls
    }

    @Test
    fun `export entry shows its label and starts the export`() = runComposeUiTest {
        val sel = TreeSelection()
        var exports = 0
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(
                        revision,
                        sel.anchor,
                        0,
                        { _, _ -> },
                        {},
                        {},
                        {},
                        TreeMenu(sel, true, {}, {}, export = TreeExportEntry("Export messages…", enabled = true) { exports++ }),
                    )
                }
            }
        }
        onNodeWithTag("row:d").performMouseInput { rightClick() }
        onNodeWithTag("menu:export").assertTextEquals("Export messages…").performClick()
        assertEquals(1, exports)
    }

    @Test
    fun `ctrl click selects several rows and shift selects a range`() = runComposeUiTest {
        val sel = TreeSelection()
        val calls = tree(sel)
        onNodeWithTag("row:a").performClick()
        onNodeWithTag("row:c").performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        onNodeWithTag("row:a").assertIsSelected()
        onNodeWithTag("row:b").assertIsNotSelected()
        onNodeWithTag("row:c").assertIsSelected()
        assertEquals("c", calls.anchor)
        onNodeWithTag("row:a").performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { click() }
            key { keyUp(Key.ShiftLeft) }
        }
        assertEquals(setOf("a", "b", "c"), sel.selected)
    }

    @Test
    fun `right click on an unselected row selects it alone and opens the menu`() = runComposeUiTest {
        val sel = TreeSelection()
        val calls = tree(sel)
        onNodeWithTag("row:a").performClick()
        onNodeWithTag("row:b").performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        onNodeWithTag("row:d").performMouseInput { rightClick() }
        assertEquals(setOf("d"), sel.selected)
        assertEquals("d", calls.anchor)
        onNodeWithText("Clear retained…").assertExists()
        onNodeWithText("Copy latest message").assertExists()
    }

    @Test
    fun `menu entries call back and close the menu`() = runComposeUiTest {
        val sel = TreeSelection()
        val calls = tree(sel)
        onNodeWithTag("row:a").performMouseInput { rightClick() }
        onNodeWithTag("menu:clear").assertIsEnabled().performClick()
        assertEquals(1, calls.clears)
        onNodeWithTag("menu:clear").assertDoesNotExist()
        onNodeWithTag("row:b").performMouseInput { rightClick() }
        onNodeWithTag("menu:copy").performClick()
        assertEquals(1, calls.copies)
    }

    @Test
    fun `clear entry is disabled when clearing is not possible`() = runComposeUiTest {
        tree(TreeSelection(), canClear = false)
        onNodeWithTag("row:a").performMouseInput { rightClick() }
        onNodeWithTag("menu:clear").assertIsNotEnabled()
        onNodeWithTag("menu:copy").assertIsEnabled()
    }

    @Test
    fun `both entries are disabled for an empty scope`() = runComposeUiTest {
        val sel = TreeSelection()
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(revision, sel.anchor, 0, { _, _ -> }, {}, {}, {}, TreeMenu(sel, false, {}, {}, canCopy = false))
                }
            }
        }
        onNodeWithTag("row:a").performMouseInput { rightClick() }
        onNodeWithTag("menu:clear").assertIsNotEnabled()
        onNodeWithTag("menu:copy").assertIsNotEnabled()
    }

    @Test
    fun `escape reduces the selection to the anchor`() = runComposeUiTest {
        var sel by mutableStateOf(TreeSelection())
        tree(sel)
        onNodeWithTag("row:a").performClick()
        onNodeWithTag("row:b").performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        onNodeWithTag("tree").performKeyInput { pressKey(Key.Escape) }
        assertEquals(setOf("b"), sel.selected)
    }

    @Test
    fun `twisty click does not change the selection`() = runComposeUiTest {
        val nested = listOf(RowSummary("p", "p", 1, true, false, 1, 1, 0, PreviewText.None))
        val sel = TreeSelection()
        setContent {
            AppTheme {
                Box(Modifier.size(900.dp, 400.dp)) {
                    TreePane(
                        revision.copy(rows = nested),
                        sel.anchor,
                        0,
                        { _, _ -> },
                        {},
                        {},
                        {},
                        TreeMenu(sel, true, {}, {}),
                    )
                }
            }
        }
        onNodeWithTag("twisty:p").performClick()
        assertEquals(emptySet<String>(), sel.selected)
    }
}
