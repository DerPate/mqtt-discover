package app.mqttdiscover.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import app.mqttdiscover.ui.theme.Tokens

internal object TreeColumns {
    val gap = 10.dp
    val topics = 58.dp
    val messages = 76.dp
    val last = 58.dp
    val minTopic = 170.dp
    const val TOPIC_WEIGHT = 1.1f
    const val PREVIEW_WEIGHT = 1.5f
}

internal val monoStyle get() = TextStyle(fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize, color = Tokens.text, fontFeatureSettings = "tnum")

@Composable
internal fun TreeRow(row: RowSummary, selected: Boolean, nowNanos: Long, onToggle: (String, Boolean) -> Unit, onSelect: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(22.dp)
            .background(if (selected) Tokens.accentSoft else Color.Transparent)
            .clickable(role = Role.Button) { onSelect(row.path) }
            .testTag("row:${row.path}")
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(TreeColumns.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(TreeColumns.TOPIC_WEIGHT).widthIn(min = TreeColumns.minTopic).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            // The indent and the triangle form one target over the full row height; the glyph alone is too small to hit with a mouse.
            Box(
                Modifier.width(14.dp * (row.depth - 1) + 16.dp).fillMaxHeight().let {
                    if (row.hasChildren) it.clickable(role = Role.Button) { onToggle(row.path, !row.expanded) }.testTag("twisty:${row.path}") else it
                },
            ) {
                if (row.hasChildren) {
                    Box(Modifier.align(Alignment.CenterEnd).width(16.dp), contentAlignment = Alignment.Center) {
                        Text(if (row.expanded) "▾" else "▸", style = monoStyle.copy(color = Tokens.faint))
                    }
                }
            }
            if (row.segment.isEmpty()) {
                Text("(empty level)", style = monoStyle.copy(color = Tokens.faint), maxLines = 1)
            } else {
                Text(row.segment, style = monoStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        NumberCell(if (row.descendantTopics == 0) "–" else row.descendantTopics.grouped(), TreeColumns.topics, "topics:${row.path}", row.descendantTopics == 0)
        NumberCell(row.messages.grouped(), TreeColumns.messages, "messages:${row.path}", false)
        Row(Modifier.width(TreeColumns.last), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            val age = nowNanos - row.lastActivityNanos
            Box(Modifier.size(6.dp).alpha(AgeFormat.activityAlpha(age)).background(Tokens.activity, CircleShape))
            Text(AgeFormat.format(age), style = monoStyle.copy(color = Tokens.muted), maxLines = 1)
        }
        Preview(row)
    }
}

@Composable
private fun NumberCell(text: String, width: androidx.compose.ui.unit.Dp, tag: String, faint: Boolean) {
    Text(
        text,
        style = monoStyle.copy(color = if (faint) Tokens.faint else Tokens.text, textAlign = TextAlign.End),
        maxLines = 1,
        modifier = Modifier.width(width).testTag(tag),
    )
}

@Composable
private fun RowScope.Preview(row: RowSummary) {
    val faint = SpanStyle(color = Tokens.faint)
    val text = buildAnnotatedString {
        when (val p = row.preview) {
            PreviewText.None -> {}
            PreviewText.Empty -> withStyle(faint) { append("0 bytes") }
            is PreviewText.Text -> append(p.text)
            is PreviewText.Large -> {
                withStyle(faint) { append(p.sizeLabel) }
                append(" ")
                append(p.text)
                append("…")
            }
            PreviewText.NotRetained -> withStyle(faint) { append("payload not kept (over the size limit)") }
        }
    }
    Text(
        text,
        style = monoStyle.copy(color = Tokens.muted),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(TreeColumns.PREVIEW_WEIGHT).testTag("preview:${row.path}"),
    )
}
