package app.mqttexplorer.ui.inspect

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.mqttexplorer.core.grouped
import app.mqttexplorer.payload.GutterMode
import app.mqttexplorer.payload.PayloadView
import app.mqttexplorer.payload.SearchState
import app.mqttexplorer.ui.theme.Tokens

/**
 * Virtualized, read-only payload rows (spec §5): only visible rows are decoded and highlighted, so a 25 MB payload
 * costs one row index, not one text layout.
 */
@Composable
fun PayloadViewer(view: PayloadView.Ready, search: SearchState, query: String, modifier: Modifier = Modifier) {
    val listState = remember(view.record, view.mode) { LazyListState() }
    val firstMatch = (search as? SearchState.Done)?.takeIf { it.selectionRevision == view.selectionRevision }?.result?.matchRows?.firstOrNull()
    LaunchedEffect(view, firstMatch) { if (firstMatch != null) listState.scrollToItem(firstMatch) }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(view.index.rowCount) { row -> PayloadRow(view, row, query) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun PayloadRow(view: PayloadView.Ready, row: Int, query: String) {
    val index = view.index
    val gutter = when (view.gutter) {
        GutterMode.BYTE_OFFSETS -> index.rowStarts[row].grouped()
        GutterMode.LINE_NUMBERS -> if (row > 0 && index.lineOfRow[row] == index.lineOfRow[row - 1]) "↪" else (index.lineOfRow[row] + 1).grouped()
    }
    val text = remember(view, row, query) {
        val raw = index.rowText(view.src, row)
        val base = if (view.json) JsonRowHighlighter.highlight(raw, index.inJsonStringAtRowStart[row]) else AnnotatedString(raw)
        markMatches(base, query)
    }
    Row(Modifier.fillMaxWidth().height(18.dp)) {
        Text(
            gutter, color = Tokens.faint, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize, textAlign = TextAlign.End, maxLines = 1,
            modifier = Modifier.width(92.dp).padding(end = 12.dp).testTag("gutter"),
        )
        Text(text, color = Tokens.text, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize, maxLines = 1, softWrap = false)
    }
}

private fun markMatches(base: AnnotatedString, query: String): AnnotatedString {
    if (query.isEmpty()) return base
    val b = AnnotatedString.Builder(base)
    var i = base.text.indexOf(query, ignoreCase = true)
    while (i >= 0) {
        b.addStyle(SpanStyle(background = Tokens.warn.copy(alpha = 0.35f)), i, i + query.length)
        i = base.text.indexOf(query, i + query.length, ignoreCase = true)
    }
    return b.toAnnotatedString()
}

