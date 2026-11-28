package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffKind
import app.mqttdiscover.compare.DiffRow
import app.mqttdiscover.compare.DiffText
import app.mqttdiscover.core.grouped
import app.mqttdiscover.ui.theme.Tokens

/**
 * Unified diff rows (design §5.1), painted like payload rows: a line-number gutter (left side for removed rows, right
 * side otherwise), a −/+ marker and the line, with JSON highlighting when both sides were formatted.
 */
@Composable
fun DiffViewer(view: CompareView.Ready, modifier: Modifier = Modifier) {
    val listState = remember(view.compareRevision) { LazyListState() }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            itemsIndexed(view.result.rows) { _, row -> DiffLine(row, view.formattedJson) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun DiffLine(row: DiffRow, json: Boolean) {
    val style = DiffStyle.of(row.kind)
    val gutter = (if (row.kind == DiffKind.REMOVED) row.leftLine else row.rightLine)?.grouped().orEmpty()
    val text = remember(row, json) {
        when {
            row.kind == DiffKind.GAP -> AnnotatedString(DiffText.gapLabel(row.gapLines))
            json -> JsonRowHighlighter.highlight(row.text, false)
            else -> AnnotatedString(row.text)
        }
    }
    Row(Modifier.fillMaxWidth().height(18.dp).background(style.background)) {
        PaintedRowText(
            AnnotatedString(gutter),
            Modifier.width(60.dp).padding(end = 8.dp).testTag("diff-gutter"),
            color = Tokens.faint,
            alignEnd = true,
        )
        PaintedRowText(
            AnnotatedString(style.marker),
            Modifier.width(16.dp).testTag("diff-marker"),
            color = style.markerColor,
        )
        PaintedRowText(
            text,
            Modifier.weight(1f).testTag("diff-row"),
            color = if (row.kind == DiffKind.GAP) Tokens.faint else Tokens.text,
        )
    }
}

private class DiffStyle(val background: Color, val marker: String, val markerColor: Color) {
    companion object {
        private val removed = DiffStyle(Tokens.diffRemovedBg, "−", Tokens.err)
        private val added = DiffStyle(Tokens.diffAddedBg, "+", Tokens.ok)
        private val plain = DiffStyle(Tokens.bg, "", Tokens.faint)

        fun of(kind: DiffKind) = when (kind) {
            DiffKind.REMOVED -> removed
            DiffKind.ADDED -> added
            DiffKind.SAME, DiffKind.GAP -> plain
        }
    }
}
