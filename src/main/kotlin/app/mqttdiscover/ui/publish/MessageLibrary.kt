package app.mqttdiscover.ui.publish

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

enum class LibraryMode { RECENT, SAVED }

/** One message in the Recent sends or Saved messages list. [loadable] is false when its content was not kept. */
data class LibraryRow(val id: String, val title: String, val detail: String, val loadable: Boolean)

/**
 * The Recent sends and Saved messages dialog (design §3.6, mockup library). Loading never sends; replacing a draft
 * that has content asks first. Saved messages also offer Rename and Delete.
 */
@Composable
fun MessageLibraryContent(
    title: String,
    empty: String,
    rows: List<LibraryRow>,
    dirty: Boolean,
    onLoad: (String) -> Unit,
    onClose: () -> Unit,
    onRename: ((String) -> Unit)? = null,
    onDelete: ((String) -> Unit)? = null,
) {
    var confirming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        val shape = RoundedCornerShape(4.dp)
        Column(Modifier.fillMaxWidth().weight(1f).background(Tokens.bg, shape).border(1.dp, Tokens.line, shape)) {
            if (rows.isEmpty()) {
                Text(empty, color = Tokens.muted, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.padding(10.dp))
            }
            LazyColumn {
                items(rows, key = { it.id }) { row ->
                    LibraryRowView(
                        row,
                        onLoad = { if (dirty) confirming = row.id else onLoad(row.id) },
                        onRename,
                        onDelete?.let { { id: String -> deleting = id } },
                    )
                }
            }
        }
        confirming?.let { id ->
            Confirm("Discard the current draft and load this message?", "Discard and load", onConfirm = {
                confirming = null
                onLoad(id)
            }, onCancel = { confirming = null })
        }
        deleting?.let { id ->
            Confirm("Delete this saved message?", "Delete message", onConfirm = {
                deleting = null
                onDelete?.invoke(id)
            }, onCancel = { deleting = null })
        }
        Row {
            Spacer(Modifier.weight(1f))
            ToolButton("Close", onClose)
        }
    }
}

@Composable
private fun LibraryRowView(row: LibraryRow, onLoad: () -> Unit, onRename: ((String) -> Unit)?, onDelete: ((String) -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.title, color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
            Text(row.detail, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        }
        ToolButton("Load draft", onLoad, enabled = row.loadable)
        onRename?.let { ToolButton("Rename", { it(row.id) }) }
        onDelete?.let { ToolButton("Delete", { it(row.id) }) }
    }
}

@Composable
private fun Confirm(question: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(question, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.weight(1f))
        ToolButton(action, onConfirm, primary = true)
        ToolButton("Cancel", onCancel)
    }
}

/** "Name this saved message" or "New message name"; the store's refusal stays visible under the field. */
@Composable
fun NamePromptContent(prompt: NamePrompt, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember(prompt.title, prompt.renameId) { mutableStateOf(prompt.initial) }
    Column(Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(prompt.title, color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        TextInput(name, { name = it }, Modifier.fillMaxWidth(), tag = "message-name", onSubmit = { onSubmit(name) })
        prompt.error?.let { Text(it, color = Tokens.err, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f))
            ToolButton("Cancel", onCancel)
            ToolButton("Save", { onSubmit(name) }, primary = true, enabled = name.isNotBlank())
        }
    }
}
