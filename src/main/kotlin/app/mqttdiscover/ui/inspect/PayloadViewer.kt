package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.JsonBlocks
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
fun PayloadViewer(
    view: PayloadView.Ready,
    search: SearchState,
    query: String,
    modifier: Modifier = Modifier,
    folding: JsonFolding? = null,
) {
    val firstMatch = (search as? SearchState.Done)?.takeIf {
        it.selectionRevision == view.selectionRevision && it.query == query
    }?.result?.matchRows?.firstOrNull()
    PayloadRows(view.src, view.index, view.json, view.gutter, view.record to view.mode, firstMatch, query, modifier, folding)
}

/** Hex or Base64 rows of the original bytes; each visible row is encoded when drawn (design §3.5). */
@Composable
fun EncodedPayloadViewer(view: PayloadView.Bytes, modifier: Modifier = Modifier) {
    val rows = view.rows
    val listState = remember(view.record, rows.encoding) { LazyListState() }
    val gutterWidth = gutterWidth("0", if (rows.rowCount == 0) "0" else rows.rowStart(rows.rowCount - 1).grouped())
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(rows.rowCount) { row ->
                val text = remember(rows, row) { AnnotatedString(rows.rowText(row)) }
                Row(Modifier.fillMaxWidth().height(18.dp)) {
                    PaintedRowText(
                        AnnotatedString(rows.rowStart(row).grouped()),
                        Modifier.width(gutterWidth).padding(end = 12.dp).testTag("gutter"),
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
    folding: JsonFolding? = null,
) {
    val listState = remember(key) { LazyListState() }
    ShowMatch(listState, index, key, firstMatch, query, folding)
    // The last line number, not the last row's label: a wrapped last row is labelled "↪".
    val widest = if (gutter == GutterMode.BYTE_OFFSETS) gutterLabel(index, gutter, index.rowCount - 1) else index.lineCount.grouped()
    val gutterWidth = gutterWidth(gutterLabel(index, gutter, 0), widest)
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(folding?.rows?.rowCount ?: index.rowCount) { visible ->
                PayloadRow(src, index, json, gutter, gutterWidth, folding?.rows?.rowAt(visible) ?: visible, query, folding)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** Scrolls to the first match; for a new query, the folded blocks around it are opened first (D49). */
@Composable
private fun ShowMatch(listState: LazyListState, index: RowIndex, key: Any, firstMatch: Int?, query: String, folding: JsonFolding?) {
    val current by rememberUpdatedState(folding)
    LaunchedEffect(key, firstMatch, query) {
        if (query.isEmpty()) folding?.reveal(null, query)
        if (firstMatch == null) return@LaunchedEffect
        folding?.reveal(index.lineOfRow[firstMatch], query)
        // The opened rows are in the list only after the next frame.
        if (folding != null) withFrameNanos { }
        listState.scrollToItem(current?.rows?.visibleOf(firstMatch) ?: firstMatch)
    }
}

@Composable
private fun PayloadRow(
    src: ByteSource,
    index: RowIndex,
    json: Boolean,
    gutterMode: GutterMode,
    gutterWidth: Dp,
    row: Int,
    query: String,
    folding: JsonFolding?,
) {
    val folded = folding?.rows?.foldAt(row) ?: -1
    val gutter = gutterLabel(index, gutterMode, row)
    val text = remember(src, index, row, query, json, folded, Tokens.theme) {
        val raw = index.rowText(src, row)
        val base = if (json) JsonRowHighlighter.highlight(raw, index.inJsonStringAtRowStart[row]) else AnnotatedString(raw)
        val marked = markMatches(base, query)
        if (folding == null || folded < 0) marked else foldedText(marked, folding.blocks, folded, src, index)
    }
    Row(Modifier.fillMaxWidth().height(18.dp)) {
        PaintedRowText(
            AnnotatedString(gutter),
            Modifier.width(gutterWidth).padding(end = 12.dp).testTag("gutter"),
            color = Tokens.faint,
            alignEnd = true,
        )
        if (folding != null) FoldColumn(folding, index, row)
        val open = if (folding == null || folded < 0) {
            Modifier
        } else {
            Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClickLabel = "Expand") {
                folding.set(folded, folded = false, inside = false)
            }
        }
        PaintedRowText(text, Modifier.weight(1f).then(open).testTag("payload-row"))
    }
}

/** `"axes": [ … 2 items ],`: the opening line, the block's size and its closing line. */
private fun foldedText(open: AnnotatedString, blocks: JsonBlocks, block: Int, src: ByteSource, index: RowIndex) = buildAnnotatedString {
    append(open)
    append(' ')
    withStyle(SpanStyle(color = Tokens.muted, background = Tokens.hover)) { append(" … ${blocks.sizeLabel(block)} ") }
    append(' ')
    append(index.rowText(src, index.firstRowOfLine(blocks.lastLine(block))).trim())
}

private fun gutterLabel(index: RowIndex, mode: GutterMode, row: Int): String = when {
    row < 0 -> "0"
    mode == GutterMode.BYTE_OFFSETS -> index.rowStarts[row].grouped()
    row > 0 && index.lineOfRow[row] == index.lineOfRow[row - 1] -> "↪"
    else -> (index.lineOfRow[row] + 1).grouped()
}

/** Digits the gutter must hold: the wider of its first and last labels, never fewer than three (D44). */
internal fun gutterChars(first: String, last: String): Int = maxOf(MIN_GUTTER_CHARS, first.length, last.length)

private const val MIN_GUTTER_CHARS = 3

/** Width for [gutterChars] monospace digits plus the 12-dp gap to the row and a little slack, instead of a fixed 92 dp. */
@Composable
private fun gutterWidth(first: String, last: String): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val chars = gutterChars(first, last)
    // The whole run is measured: one digit's width rounded to pixels, times ten, can come out short.
    val width = remember(measurer, density, chars) {
        measurer.measure(
            "0".repeat(chars),
            TextStyle(fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize),
            softWrap = false,
        ).size.width
    }
    return with(density) { width.toDp() } + 16.dp
}

private fun markMatches(base: AnnotatedString, query: String): AnnotatedString {
    if (query.isEmpty()) return base
    val b = AnnotatedString.Builder(base)
    var i = base.text.indexOf(query, ignoreCase = true)
    while (i >= 0) {
        b.addStyle(SpanStyle(background = Tokens.searchMatch), i, i + query.length)
        i = base.text.indexOf(query, i + query.length, ignoreCase = true)
    }
    return b.toAnnotatedString()
}
