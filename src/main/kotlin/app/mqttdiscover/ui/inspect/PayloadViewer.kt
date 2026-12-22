package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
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
import app.mqttdiscover.payload.RowWrap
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
        it.index === view.index && it.query == query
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
    val pan = remember(key) { RowPan() }
    val charWidth = rowCharWidth()
    KeepTopRow(listState, key, index, folding)
    ShowMatch(listState, src, index, key, firstMatch, query, folding) { from, to -> pan.reveal(from * charWidth, to * charWidth) }
    // The text's size, not the last row's offset: that one depends on the wrap, which depends on this width.
    val gutterWidth = gutterWidth("0", (if (gutter == GutterMode.BYTE_OFFSETS) src.size else index.lineCount).grouped())
    val beside = with(LocalDensity.current) { (gutterWidth + (if (folding == null) 0.dp else FOLD_COLUMN) + SCROLLBAR).toPx() }
    val widest = maxOf(index.widestRow, folding?.rows?.let { if (it.anyFolded) it.widestFold + FOLD_LABEL_CHARS else 0 } ?: 0)
    Box(
        modifier.fillMaxSize()
            .scrollable(rememberScrollableState { -pan.moveBy(-it) }, Orientation.Horizontal, enabled = pan.needed),
    ) {
        var width by remember { mutableIntStateOf(0) }
        SideEffect { if (width > 0) pan.fit(widest * charWidth, width - beside) }
        LazyColumn(
            Modifier.fillMaxSize().onSizeChanged { width = it.width },
            state = listState,
            contentPadding = PaddingValues(bottom = if (pan.needed) SCROLLBAR else 0.dp),
        ) {
            items(folding?.rows?.rowCount ?: index.rowCount) { visible ->
                PayloadRow(src, index, json, gutter, gutterWidth, folding?.rows?.rowAt(visible) ?: visible, query, folding, pan)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        if (pan.needed) {
            HorizontalScrollbar(
                pan,
                Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = gutterWidth, end = SCROLLBAR).testTag("row-pan"),
                // Easy to see: it is the only sign that rows go on past the edge.
                style = LocalScrollbarStyle.current.copy(unhoverColor = Tokens.faint.copy(alpha = 0.6f), hoverColor = Tokens.muted),
            )
        }
    }
}

/** When the text is wrapped differently (D50), what was at the top stays there. */
@Composable
private fun KeepTopRow(listState: LazyListState, key: Any, index: RowIndex, folding: JsonFolding?) {
    val drawn = remember(key) { arrayOfNulls<Pair<RowIndex, JsonFolding?>>(1) }
    SideEffect {
        val old = drawn[0]
        if (old != null && old.first !== index) {
            val top = listState.firstVisibleItemIndex
            val row = index.rowOf(old.first.rowStarts[(old.second?.rows?.rowAt(top) ?: top).coerceAtMost(old.first.rowCount - 1)])
            listState.requestScrollToItem(folding?.rows?.visibleOf(row) ?: row, listState.firstVisibleItemScrollOffset)
        }
        drawn[0] = index to folding
    }
}

/** Shows the first match, once per search; for a new query, the folded blocks around it are opened first (D49). */
@Composable
private fun ShowMatch(
    listState: LazyListState,
    src: ByteSource,
    index: RowIndex,
    key: Any,
    firstMatch: Int?,
    query: String,
    folding: JsonFolding?,
    showColumns: (from: Int, to: Int) -> Unit,
) {
    val current by rememberUpdatedState(folding)
    // The query already shown for this message: rewrapping searches again, but must not scroll again.
    val shown = remember(key) { arrayOf("") }
    LaunchedEffect(key, firstMatch, query) {
        if (query.isEmpty()) {
            folding?.reveal(null, query)
            shown[0] = ""
        }
        if (firstMatch == null || shown[0] == query) return@LaunchedEffect
        shown[0] = query
        folding?.reveal(index.lineOfRow[firstMatch], query)
        // The opened rows are in the list only after the next frame.
        if (folding != null) withFrameNanos { }
        listState.scrollToItem(current?.rows?.visibleOf(firstMatch) ?: firstMatch)
        val column = index.rowText(src, firstMatch).indexOf(query, ignoreCase = true)
        if (column >= 0) showColumns(column, column + query.length)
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
    pan: RowPan,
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
        PaintedRowText(text, Modifier.weight(1f).then(open).testTag("payload-row"), pan = pan::offset)
    }
}

private val SCROLLBAR = 12.dp

/** Room for `" … 500,000 items  ],"` after the opening line. */
private const val FOLD_LABEL_CHARS = 21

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
internal fun gutterChars(first: String, last: String): Int = maxOf(RowWrap.MIN_GUTTER_CHARS, first.length, last.length)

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
