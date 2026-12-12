package app.mqttdiscover.ui.export

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.export.ExportSource
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

/** "Export history" (D33, mockup): scope line, the two modes, the suggested file name and Save to file…. */
@Composable
fun ExportDialogContent(
    state: ExportUiState.Dialog,
    source: ExportSource?,
    fileName: (ExportMode) -> String,
    onSave: (ExportMode) -> Unit,
    onCancel: () -> Unit,
) {
    var sharing by remember { mutableStateOf(false) }
    var readable by remember { mutableStateOf(true) }
    val mode = when {
        !sharing -> ExportMode.SCRIPTS
        readable -> ExportMode.SHARING_MARKDOWN
        else -> ExportMode.SHARING
    }
    Column(Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(scopeLine(state), color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        ModeCard(
            "For scripts",
            "JSON Lines, one message per line, oldest first. Works with jq as is.",
            !sharing,
            { sharing = false },
        )
        ModeCard("For sharing (Jira)", sharingText(source, readable), sharing, { sharing = true }) {
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                FormatOption("Readable (Markdown)", readable, sharing) { readable = true }
                FormatOption("Technical (JSON Lines)", !readable, sharing) { readable = false }
            }
        }
        Text(fileName(mode), color = Tokens.muted, fontSize = Tokens.hintSize, fontFamily = Tokens.monoFont)
        Text(
            (
                if (mode == ExportMode.SHARING_MARKDOWN) {
                    "Binary payloads are not shown, and payloads over 10 KB are shortened."
                } else {
                    "Payloads that are not UTF-8 text are written as Base64."
                }
                ) + " History is session-only: export what you need before you close the app.",
            color = Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
        )
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            ToolButton("Cancel", onCancel)
            ToolButton("Save to file…", { onSave(mode) }, enabled = state.records > 0)
        }
    }
}

private fun scopeLine(s: ExportUiState.Dialog) = buildAnnotatedString {
    val n = s.records.toLong()
    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("${n.grouped()} ${if (n == 1L) "message" else "messages"}") }
    when (s.scope) {
        is ExportScope.Topic -> append(" of the topic ${s.scope.path} in history.")
        is ExportScope.Subtree -> append(" of the subtree ${s.scope.path} and the topics below it in history.")
    }
}

private fun sharingText(s: ExportSource?, readable: Boolean): String {
    val env = s?.let { "the environment ${it.profileName} (${it.host}:${it.port}), " } ?: ""
    val facts = "the app version, ${env}the subscriptions, the time range and any missing messages"
    val what = if (readable) "A summary of $facts, then each message with its payload." else "Adds a first line that names $facts."
    return "$what It never includes the client ID, the username, passwords or key files."
}

@Composable
private fun ModeCard(title: String, text: String, selected: Boolean, onSelect: () -> Unit, options: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(4.dp)
    Row(
        Modifier.fillMaxWidth()
            .border(1.dp, if (selected) Tokens.accent else Tokens.line, shape)
            .background(if (selected) Tokens.accent.copy(alpha = 0.08f) else Tokens.panel, shape)
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected, onSelect, colors = RadioButtonDefaults.colors(selectedColor = Tokens.accent, unselectedColor = Tokens.muted))
        Column {
            Text(title, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, fontWeight = FontWeight.Medium)
            Text(text, color = Tokens.muted, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
            options()
        }
    }
}

/** One format under the sharing card (D41); enabled only while that card is selected. */
@Composable
private fun FormatOption(text: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = Tokens.accent, unselectedColor = Tokens.muted),
        )
        Text(text, color = if (enabled) Tokens.text else Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
    }
}

/** Export progress or result at the start of the status strip, like the retained-clear batch (mockup). */
@Composable
fun ExportStatusLine(state: ExportUiState, onCancel: () -> Unit, onShowFolder: () -> Unit, onDismiss: () -> Unit) {
    val text = when (state) {
        is ExportUiState.Running -> "Exporting ${state.path}: ${state.written.grouped()} of ${state.total.grouped()}…"
        is ExportUiState.Finished -> state.text
        ExportUiState.Idle, is ExportUiState.Dialog -> return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            color = if (state is ExportUiState.Finished && state.warn) Tokens.warn else Tokens.text,
            fontFamily = Tokens.monoFont,
            fontSize = Tokens.hintSize,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (state is ExportUiState.Running) {
            SmallButton("Cancel", "export:cancel", onCancel)
        } else {
            if ((state as ExportUiState.Finished).file != null) SmallButton("Show in folder", "export:folder", onShowFolder)
            SmallButton("×", "export:dismiss", onDismiss)
        }
    }
}

@Composable
private fun SmallButton(text: String, tag: String, onClick: () -> Unit) {
    Text(
        text,
        color = Tokens.text,
        fontFamily = Tokens.uiFont,
        fontSize = Tokens.hintSize,
        modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
