package app.mqttdiscover.ui.inspect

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.ui.theme.Tokens

/**
 * Virtualized, read-only payload rows (spec §5): only visible rows are decoded and highlighted, so a 25 MB payload
 * costs one row index, not one text layout. Rows and gutter are painted by [PaintedRowText], which frees each row's
 * native text objects right after drawing.
 */
@Composable
fun PayloadViewer(view: PayloadView.Ready, search: SearchState, query: String, modifier: Modifier = Modifier) {
    val firstMatch = (search as? SearchState.Done)?.takeIf {
        it.selectionRevision == view.selectionRevision
    }?.result?.matchRows?.firstOrNull()
    PayloadRows(view.src, view.index, view.json, view.gutter, view.record to view.mode, firstMatch, query, modifier)
}

/** Hex or Base64 rows of the original bytes; each visible row is encoded when drawn (design §3.5). */
@Composable
fun EncodedPayloadViewer(view: PayloadView.Bytes, modifier: Modifier = Modifier) {
    val rows = view.rows
    val listState = remember(view.record, rows.encoding) { LazyListState() }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(rows.rowCount) { row ->
                val text = remember(rows, row) { AnnotatedString(rows.rowText(row)) }
                Row(Modifier.fillMaxWidth().height(18.dp)) {
                    PaintedRowText(
                        AnnotatedString(rows.rowStart(row).grouped()),
                        Modifier.width(92.dp).padding(end = 12.dp).testTag("gutter"),
                        color = Tokens.faint,
                        alignEnd = true,
                    )
                    PaintedRowText(text, Modifier.weight(1f).testTag("payload-row"))
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** Rows of [src]; [key] identifies the content so the scroll position resets when it changes. */
@Composable
fun PayloadRows(
    src: ByteSource,
    index: RowIndex,
    json: Boolean,
    gutter: GutterMode,
    key: Any,
    firstMatch: Int?,
    query: String,
    modifier: Modifier = Modifier,
) {
    val listState = remember(key) { LazyListState() }
    LaunchedEffect(key, firstMatch) { if (firstMatch != null) listState.scrollToItem(firstMatch) }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(index.rowCount) { row -> PayloadRow(src, index, json, gutter, row, query) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun PayloadRow(src: ByteSource, index: RowIndex, json: Boolean, gutterMode: GutterMode, row: Int, query: String) {
    val gutter = when (gutterMode) {
        GutterMode.BYTE_OFFSETS -> index.rowStarts[row].grouped()

        GutterMode.LINE_NUMBERS -> if (row > 0 &&
            index.lineOfRow[row] == index.lineOfRow[row - 1]
        ) {
            "↪"
        } else {
            (index.lineOfRow[row] + 1).grouped()
        }
    }
    val text = remember(src, index, row, query, json) {
        val raw = index.rowText(src, row)
        val base = if (json) JsonRowHighlighter.highlight(raw, index.inJsonStringAtRowStart[row]) else AnnotatedString(raw)
        markMatches(base, query)
    }
    Row(Modifier.fillMaxWidth().height(18.dp)) {
        PaintedRowText(
            AnnotatedString(gutter),
            Modifier.width(92.dp).padding(end = 12.dp).testTag("gutter"),
            color = Tokens.faint,
            alignEnd = true,
        )
        PaintedRowText(text, Modifier.weight(1f).testTag("payload-row"))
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
