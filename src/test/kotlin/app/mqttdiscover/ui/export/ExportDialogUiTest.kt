package app.mqttdiscover.ui.export

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.export.ExportSource
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.ui.theme.AppTheme
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ExportDialogUiTest {
    private val source =
        ExportSource("staging", "mqtt.staging.internal", 8883, Transport.Tcp, SecurityMode.MTLS, MqttVersion.V5, listOf("plant/#"))

    @Test
    fun `subtree dialog shows scope, modes and saves with the chosen mode`() = runComposeUiTest {
        var saved: ExportMode? = null
        var cancelled = false
        setContent {
            AppTheme {
                Box(Modifier.size(560.dp, 420.dp)) {
                    ExportDialogContent(
                        ExportUiState.Dialog(ExportScope.Subtree("plant/line-2"), 200),
                        source,
                        fileName = { "staging-plant_line-2-2026-11-28T10-44Z.${it.extension}" },
                        onSave = { saved = it },
                        onCancel = { cancelled = true },
                    )
                }
            }
        }
        onNodeWithText("200 messages of the subtree plant/line-2 and the topics below it in history.").assertExists()
        onNodeWithText("For scripts").assertExists()
        onNodeWithText("JSON Lines, one message per line, oldest first. Works with jq as is.").assertExists()
        onNodeWithText("For sharing (Jira)").performClick()
        onNodeWithText("Readable (Markdown)").assertIsSelected()
        onNodeWithText("staging-plant_line-2-2026-11-28T10-44Z.md").assertExists()
        onNodeWithText(
            "A summary of the app version, the environment staging (mqtt.staging.internal:8883), the subscriptions, " +
                "the time range and any missing messages, then each message with its payload. It never includes the client ID, " +
                "the username, passwords or key files.",
        ).assertExists()
        onNodeWithText(
            "Binary payloads are not shown, and payloads over 10 KB are shortened. History is session-only: " +
                "export what you need before you close the app.",
        ).assertExists()
        onNodeWithText("Save to file…").performClick()
        assertEquals(ExportMode.SHARING_MARKDOWN, saved)
        onNodeWithText("Technical (JSON Lines)").performClick()
        onNodeWithText("staging-plant_line-2-2026-11-28T10-44Z.jsonl").assertExists()
        onNodeWithText(
            "Adds a first line that names the app version, the environment staging (mqtt.staging.internal:8883), " +
                "the subscriptions, the time range and any missing messages. It never includes the client ID, the username, " +
                "passwords or key files.",
        ).assertExists()
        onNodeWithText("Payloads that are not UTF-8 text are written as Base64.", substring = true).assertExists()
        onNodeWithText("Save to file…").performClick()
        assertEquals(ExportMode.SHARING, saved)
        onNodeWithText("Cancel").performClick()
        assertEquals(true, cancelled)
    }

    @Test
    fun `format options are disabled while For scripts is selected`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(560.dp, 420.dp)) {
                    ExportDialogContent(ExportUiState.Dialog(ExportScope.Topic("plant/a"), 3), source, { "f" }, {}, {})
                }
            }
        }
        onNodeWithText("Readable (Markdown)").assertIsNotEnabled()
        onNodeWithText("Technical (JSON Lines)").assertIsNotEnabled()
    }

    @Test
    fun `topic dialog names the topic`() = runComposeUiTest {
        setContent {
            AppTheme {
                ExportDialogContent(ExportUiState.Dialog(ExportScope.Topic("plant/a"), 1), null, { "x.jsonl" }, {}, {})
            }
        }
        onNodeWithText("1 message of the topic plant/a in history.").assertExists()
    }

    @Test
    fun `running shows Cancel and finished shows the result`() = runComposeUiTest {
        var state: ExportUiState by androidx.compose.runtime.mutableStateOf<ExportUiState>(
            ExportUiState.Running("plant/line-2", 120, 1_204),
        )
        var cancelled = false
        var dismissed = false
        setContent {
            AppTheme { ExportStatusLine(state, onCancel = { cancelled = true }, onShowFolder = {}, onDismiss = { dismissed = true }) }
        }
        onNodeWithText("Exporting plant/line-2: 120 of 1,204…").assertExists()
        onNodeWithText("Cancel").performClick()
        assertEquals(true, cancelled)
        state = ExportUiState.Finished("Exported 1,204 records to out.jsonl.", warn = false, file = Path.of("out.jsonl"))
        waitForIdle()
        onNodeWithText("Exported 1,204 records to out.jsonl.").assertExists()
        onNodeWithText("Show in folder").assertExists()
        onNodeWithText("×").performClick()
        assertEquals(true, dismissed)
    }
}
