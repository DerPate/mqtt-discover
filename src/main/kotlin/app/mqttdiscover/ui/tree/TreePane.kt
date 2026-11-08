package app.mqttdiscover.ui.tree

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Selected topic shared with the Inspect tab (slice 3). */
class SelectionState {
    var selectedPath by mutableStateOf<String?>(null)
}

@Composable
fun TreePane(
    revision: UiRevision,
    selectedPath: String?,
    nowNanos: Long,
    onToggle: (String, Boolean) -> Unit,
    onSelect: (String) -> Unit,
    onCollapseAll: () -> Unit,
    onClear: () -> Unit,
) {
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val rows = revision.rows

    fun select(path: String) {
        onSelect(path)
        val i = rows.indexOfFirst { it.path == path }
        val visible = listState.layoutInfo.visibleItemsInfo
        if (i >= 0 &&
            (visible.isEmpty() || i < visible.first().index || i > visible.last().index)
        ) {
            scope.launch { listState.scrollToItem(i) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Topics", color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
            Text(
                "${revision.totalTopics.grouped()} ${if (revision.totalTopics == 1) "topic" else "topics"} · ${revision.totalMessages.grouped()} ${if (revision.totalMessages == 1L) "message" else "messages"}",
                color = Tokens.faint,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
            )
            Spacer(Modifier.weight(1f))
            ToolButton("Collapse all", onCollapseAll)
            ToolButton("Clear workspace", onClear)
        }
        if (!revision.inventoryComplete) {
            val what = if (revision.topicCapacityReached) "Topic capacity reached" else "Topic limit reached"
            Banner("$what: ${revision.status.untrackedDeliveries.grouped()} deliveries to new topics are not shown.")
        }
        revision.status.countsIncompleteSince?.let { since ->
            val n = revision.status.ingressLoss
            Banner(
                "Counts incomplete since ${INCOMPLETE_TIME.format(since.atZone(ZoneId.systemDefault()))}: " +
                    "${n.grouped()} ${if (n == 1L) "message was" else "messages were"} dropped before processing.",
            )
        }
        HorizontalDivider(color = Tokens.line)
        ColumnHeader()
        HorizontalDivider(color = Tokens.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize()
                    .testTag("tree")
                    .focusRequester(focus)
                    .focusable()
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (val a = TreeKeyboard.action(e.key, rows, selectedPath)) {
                            is TreeAction.Select -> select(a.path)
                            is TreeAction.Toggle -> onToggle(a.path, a.expand)
                            null -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            ) {
                items(rows, key = { it.path }) { row ->
                    TreeRow(row, row.path == selectedPath, nowNanos, onToggle) { path ->
                        focus.requestFocus()
                        onSelect(path)
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        HorizontalDivider(color = Tokens.line)
        Text(
            "Counts are received deliveries since the workspace started. Structural rows show no payload.",
            color = Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ColumnHeader() {
    val style = monoStyle.copy(color = Tokens.faint, fontFamily = Tokens.uiFont, fontSize = Tokens.hintSize)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(TreeColumns.gap),
    ) {
        Text("Topic", style = style, modifier = Modifier.weight(TreeColumns.TOPIC_WEIGHT).widthIn(min = TreeColumns.minTopic))
        Text("Topics", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(TreeColumns.topics))
        Text("Messages", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(TreeColumns.messages))
        Text("Last", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(TreeColumns.last))
        Text("Payload on this exact topic", style = style, maxLines = 1, modifier = Modifier.weight(TreeColumns.PREVIEW_WEIGHT))
    }
}

private val INCOMPLETE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable
private fun Banner(text: String) {
    Text(
        text,
        color = Tokens.text,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.fillMaxWidth().background(Tokens.warn.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
