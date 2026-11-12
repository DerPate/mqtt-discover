package app.mqttdiscover.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

/** Confirmation for a bulk retained clear (D28, mockup). Cancel is the default; Escape cancels. */
@Composable
fun ClearRetainedDialogContent(
    topics: List<String>,
    belowSelected: Int,
    envName: String,
    current: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp)
            .testTag("clear:dialog")
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                    onCancel()
                    true
                } else {
                    false
                }
            },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Clear retained messages",
            color = Tokens.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
        )
        Text(
            buildAnnotatedString {
                append("Send an empty retained message to ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("${topics.size.grouped()} ${topicWord(topics.size)}") }
                append(" on ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(envName) }
                append(".")
            },
            color = Tokens.text,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
        )
        if (belowSelected > 0) {
            Text(
                "Includes ${belowSelected.grouped()} ${topicWord(belowSelected)} below the selected nodes.",
                color = Tokens.warn,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
            )
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).background(Tokens.bg, RoundedCornerShape(4.dp))
                .border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            topics.take(SHOWN).forEach { Text(it, style = monoStyle, maxLines = 1) }
            if (topics.size > SHOWN) Text("… and ${(topics.size - SHOWN).grouped()} more", style = monoStyle.copy(color = Tokens.faint))
        }
        Text(
            "Only topics shown in the tree are cleared. Retained messages on topics this client has not received stay on the broker.",
            color = Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
        )
        if (!current) {
            Text(
                "The connection changed. Close and select again.",
                color = Tokens.err,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            ToolButton("Cancel", onCancel, Modifier.testTag("clear:cancel"))
            DangerButton("Clear retained", onConfirm, current, Modifier.testTag("clear:confirm"))
        }
    }
}

@Composable
private fun DangerButton(text: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.background(if (enabled) Tokens.err else Tokens.panel, shape).border(1.dp, if (enabled) Tokens.err else Tokens.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = if (enabled) Tokens.text else Tokens.faint, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}

private fun topicWord(n: Int) = if (n == 1) "topic" else "topics"

private const val SHOWN = 10
