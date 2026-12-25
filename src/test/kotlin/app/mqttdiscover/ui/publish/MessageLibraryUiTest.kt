package app.mqttdiscover.ui.publish

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.mqttdiscover.publisher.LibraryRow
import app.mqttdiscover.publisher.NamePrompt
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MessageLibraryUiTest {
    private val rows = listOf(
        LibraryRow("2", "plant/cmd", "Published to plant/cmd on prod: PUBACK Success (0x00). · 2 B · QoS 1", loadable = true),
        LibraryRow("1", "plant/big", "Sending… · 2.0 MB · Content exceeds recall limit", loadable = false),
    )

    @Test
    fun `rows load, unavailable content is disabled, and a dirty draft asks first`() = runComposeUiTest {
        val loaded = mutableListOf<String>()
        var closed = 0
        setContent {
            AppTheme {
                MessageLibraryContent(
                    title = "Recent sends · prod",
                    empty = "Messages accepted by Send appear here during this workspace session.",
                    rows = rows,
                    dirty = true,
                    onLoad = { loaded += it },
                    onClose = { closed++ },
                )
            }
        }
        onNodeWithText("Recent sends · prod").assertExists()
        onNodeWithText("Sending… · 2.0 MB · Content exceeds recall limit").assertExists()
        onAllNodesWithText("Load draft")[1].assertIsNotEnabled()
        onAllNodesWithText("Load draft")[0].performClick()
        onNodeWithText("Discard the current draft and load this message?").assertExists()
        onNodeWithText("Cancel").performClick()
        assertEquals(emptyList(), loaded)
        onAllNodesWithText("Load draft")[0].performClick()
        onNodeWithText("Discard and load").performClick()
        assertEquals(listOf("2"), loaded)
        onNodeWithText("Close").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun `saved messages can be renamed, and deleting asks first`() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            AppTheme {
                MessageLibraryContent(
                    "Saved messages · prod",
                    "Use “Save draft as…” to keep a named message for this profile.",
                    listOf(LibraryRow("a", "Start", "plant/cmd · 2 B · QoS 1", loadable = true)),
                    dirty = false,
                    onLoad = { calls += "load:$it" },
                    onClose = {},
                    onRename = { calls += "rename:$it" },
                    onDelete = { calls += "delete:$it" },
                )
            }
        }
        onNodeWithText("Rename").performClick()
        onNodeWithText("Delete").performClick()
        onNodeWithText("Delete this saved message?").assertExists()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Delete").performClick()
        onNodeWithText("Delete message").performClick()
        onNodeWithText("Load draft").performClick()
        assertEquals(listOf("rename:a", "delete:a", "load:a"), calls)
    }

    @Test
    fun `the name prompt submits the typed name and shows a refusal`() = runComposeUiTest {
        val submitted = mutableListOf<String>()
        setContent {
            AppTheme {
                NamePromptContent(
                    NamePrompt("Name this saved message", "", error = "A saved message already has this name."),
                    onSubmit = { submitted += it },
                    onCancel = {},
                )
            }
        }
        onNodeWithText("Name this saved message").assertExists()
        onNodeWithText("A saved message already has this name.").assertExists()
        onNodeWithTag("message-name").performTextInput("Start")
        onNodeWithText("Save").performClick()
        assertEquals(listOf("Start"), submitted)
    }

    @Test
    fun `an empty library explains itself`() = runComposeUiTest {
        setContent {
            AppTheme {
                MessageLibraryContent(
                    "Recent sends · prod",
                    "Messages accepted by Send appear here during this workspace session.",
                    emptyList(),
                    dirty = false,
                    onLoad = {},
                    onClose = {},
                )
            }
        }
        onNodeWithText("Messages accepted by Send appear here during this workspace session.").assertExists()
    }
}
