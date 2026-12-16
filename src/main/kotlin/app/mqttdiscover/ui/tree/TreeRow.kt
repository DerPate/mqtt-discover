package app.mqttdiscover.ui.tree

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.theme.Tokens

internal object TreeColumns {
    val gap = 10.dp
    val topics = 58.dp
    val messages = 76.dp
    val last = 58.dp
    val minTopic = 170.dp
    const val TOPIC_WEIGHT = 1.1f
    const val PREVIEW_WEIGHT = 1.5f
    private val previewFrom = 560.dp
    private val topicsFrom = 420.dp
    private val messagesFrom = 350.dp

    /** Columns that fit a tree pane [paneWidth] wide (D44); Topic and Last always stay. */
    fun visibleFor(paneWidth: Dp) = VisibleColumns(
        preview = paneWidth >= previewFrom,
        topics = paneWidth >= topicsFrom,
        messages = paneWidth >= messagesFrom,
    )
}

/** Widths of the count columns: at least the defaults, wider when the workspace totals need more digits (D44). */
internal data class CountWidths(val topics: Dp = TreeColumns.topics, val messages: Dp = TreeColumns.messages)

/** No row counts more than the workspace totals, so columns as wide as the totals hold every row's count. */
@Composable
internal fun countWidths(topics: Int, messages: Long): CountWidths {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(topics, messages, measurer, density) {
        fun width(n: String) = with(density) { measurer.measure(n, monoStyle, softWrap = false).size.width.toDp() }
        CountWidths(
            topics = maxOf(TreeColumns.topics, width(topics.grouped())),
            messages = maxOf(TreeColumns.messages, width(messages.grouped())),
        )
    }
}

/** Which optional tree columns are shown; a hidden column's values stay in the row tooltip. */
internal data class VisibleColumns(val preview: Boolean, val topics: Boolean, val messages: Boolean) {
    /** "Hidden: Payload · Topics", or null when every column is shown. */
    val hiddenLabel: String?
        get() = listOfNotNull("Payload".takeIf { !preview }, "Topics".takeIf { !topics }, "Messages".takeIf { !messages })
            .takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "Hidden: ")

    companion object {
        val ALL = VisibleColumns(preview = true, topics = true, messages = true)
    }
}

/** "a/b · 12 topics · 340 messages · last 3s ago": the row's values, including those of hidden columns. */
internal fun rowTooltip(row: RowSummary, ageNanos: Long): String = buildList {
    add(row.path)
    if (row.descendantTopics > 0) add("${row.descendantTopics.grouped()} ${if (row.descendantTopics == 1) "topic" else "topics"}")
    add("${row.messages.grouped()} ${if (row.messages == 1L) "message" else "messages"}")
    add("last ${AgeFormat.format(ageNanos)} ago")
}.joinToString(" · ")

internal val monoStyle get() = TextStyle(
    fontFamily = Tokens.monoFont,
    fontSize = Tokens.monoSize,
    color = Tokens.text,
    fontFeatureSettings = "tnum",
)

/** A row click: [ctrl] (or Cmd) and [shift] as held at release; [secondary] is a right click. */
internal data class RowClick(val path: String, val ctrl: Boolean, val shift: Boolean, val secondary: Boolean)

@Composable
internal fun TreeRow(
    row: RowSummary,
    selected: Boolean,
    nowNanos: Long,
    onToggle: (String, Boolean) -> Unit,
    canExpand: Boolean = true,
    columns: VisibleColumns = VisibleColumns.ALL,
    counts: CountWidths = CountWidths(),
    onClick: (RowClick) -> Unit,
) {
    Tooltip(rowTooltip(row, nowNanos - row.lastActivityNanos)) {
        RowContent(row, selected, nowNanos, onToggle, canExpand, columns, counts, onClick)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RowContent(
    row: RowSummary,
    selected: Boolean,
    nowNanos: Long,
    onToggle: (String, Boolean) -> Unit,
    canExpand: Boolean,
    columns: VisibleColumns,
    counts: CountWidths,
    onClick: (RowClick) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(22.dp)
            .background(if (selected) Tokens.accentSoft else Color.Transparent)
            // Release, not press: the twisty's clickable consumes its release, so expanding never selects.
            .onPointerEvent(PointerEventType.Release) { e ->
                if (e.changes.any { it.isConsumed }) return@onPointerEvent
                val m = e.keyboardModifiers
                onClick(RowClick(row.path, m.isCtrlPressed || m.isMetaPressed, m.isShiftPressed, e.button == PointerButton.Secondary))
            }
            .semantics {
                role = Role.Button
                this.selected = selected
            }
            .testTag("row:${row.path}")
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(TreeColumns.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopicCell(row, canExpand, onToggle)
        if (columns.topics) {
            val none = row.descendantTopics == 0
            NumberCell(if (none) "–" else row.descendantTopics.grouped(), counts.topics, "topics:${row.path}", none)
        }
        if (columns.messages) NumberCell(row.messages.grouped(), counts.messages, "messages:${row.path}", false)
        Row(
            Modifier.width(TreeColumns.last),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val age = nowNanos - row.lastActivityNanos
            Box(Modifier.size(6.dp).alpha(AgeFormat.activityAlpha(age)).background(Tokens.activity, CircleShape))
            Text(AgeFormat.format(age), style = monoStyle.copy(color = Tokens.muted), maxLines = 1)
        }
        if (columns.preview) Preview(row)
    }
}

/** Indent, twisty and the topic segment; the indent and the twisty form one toggle target. */
@Composable
private fun RowScope.TopicCell(row: RowSummary, canExpand: Boolean, onToggle: (String, Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.weight(TreeColumns.TOPIC_WEIGHT).widthIn(min = TreeColumns.minTopic).fillMaxHeight(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The indent and the triangle form one target over the full row height; the glyph alone is too small to hit with a mouse.
        val toggle = remember { MutableInteractionSource() }
        val hovered by toggle.collectIsHoveredAsState()
        Box(
            Modifier.width(14.dp * (row.depth - 1) + 16.dp).fillMaxHeight().let {
                if (row.hasChildren && canExpand) {
                    it.hoverable(toggle)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(toggle, indication = null, role = Role.Button) { onToggle(row.path, !row.expanded) }
                        .testTag("twisty:${row.path}")
                } else {
                    it
                }
            },
        ) {
            if (row.hasChildren) {
                Box(Modifier.align(Alignment.CenterEnd).size(16.dp, 18.dp), contentAlignment = Alignment.Center) {
                    if (hovered) {
                        Box(
                            Modifier.matchParentSize().background(
                                Tokens.hover,
                                RoundedCornerShape(3.dp),
                            ).testTag("twisty-hover:${row.path}"),
                        )
                    }
                    Triangle(
                        row.expanded,
                        if (hovered) Tokens.text else Tokens.muted,
                        Modifier.size(9.dp).testTag("twisty-glyph:${row.path}"),
                    )
                }
            }
        }
        if (row.segment.isEmpty()) {
            Text("(empty level)", style = monoStyle.copy(color = Tokens.faint), maxLines = 1)
        } else {
            Text(row.segment, style = monoStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Solid ▶ (collapsed) or ▼ (expanded), drawn as a shape so it stays crisp at any scale. */
@Composable
private fun Triangle(expanded: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            if (expanded) {
                moveTo(0f, size.height * 0.2f)
                lineTo(size.width, size.height * 0.2f)
                lineTo(size.width / 2, size.height * 0.9f)
            } else {
                moveTo(size.width * 0.2f, 0f)
                lineTo(size.width * 0.9f, size.height / 2)
                lineTo(size.width * 0.2f, size.height)
            }
            close()
        }
        drawPath(path, color)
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
