package app.mqttdiscover.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.theme.Tokens
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ColumnsAnchor { BUTTON, HIDDEN, HEADER }

/** [content] with the Columns ▾ menu opening just below it when [anchor] is the open one. */
@Composable
internal fun Anchored(anchor: ColumnsAnchor, menuAt: @Composable (ColumnsAnchor, IntOffset) -> Unit, content: @Composable () -> Unit) {
    var height by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        content()
        menuAt(anchor, IntOffset(0, height))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ColumnHeader(
    arranged: ColumnLayout,
    counts: CountWidths,
    openColumns: ((ColumnsAnchor) -> Unit)?,
    columnsMenuAt: @Composable (ColumnsAnchor, IntOffset) -> Unit,
    /** A new Topic width, or null for automatic; null hides the grip. */
    onTopicWidth: ((Dp?) -> Unit)?,
) {
    val columns = arranged.visible
    val style = monoStyle.copy(color = Tokens.faint, fontFamily = Tokens.uiFont, fontSize = Tokens.hintSize)
    var rightClickAt by remember { mutableStateOf(IntOffset.Zero) }
    Box(
        Modifier.fillMaxWidth().testTag("columns:header").let { m ->
            if (openColumns == null) {
                m
            } else {
                m.onPointerEvent(PointerEventType.Press) { e ->
                    if (e.button == PointerButton.Secondary) {
                        rightClickAt = e.changes.first().position.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) }
                        openColumns(ColumnsAnchor.HEADER)
                    }
                }
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(TreeColumns.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var cellWidth by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            Box(topicModifier(arranged.topicWidth).onSizeChanged { cellWidth = it.width }) {
                Text("Topic", style = style, modifier = Modifier.align(Alignment.CenterStart))
                onTopicWidth?.let { set ->
                    TopicGrip(Modifier.align(Alignment.CenterEnd), { arranged.topicWidth ?: with(density) { cellWidth.toDp() } }, set)
                }
            }
            if (columns.topics) Text("Topics", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(counts.topics))
            if (columns.messages) {
                Text("Messages", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(counts.messages))
            }
            if (columns.last) Text("Last", style = style.copy(textAlign = TextAlign.End), modifier = Modifier.width(TreeColumns.last))
            if (columns.preview) {
                Text(
                    "Payload on this exact topic",
                    style = style,
                    maxLines = 1,
                    modifier = Modifier.weight(previewWeight(arranged.topicWidth)),
                )
            }
        }
        columnsMenuAt(ColumnsAnchor.HEADER, rightClickAt)
    }
}

/**
 * Drag sets the Topic width to its width at the press plus how far the pointer moved, measured in the window: the
 * grip moves with the column edge, so deltas in its own coordinates would fall behind. Double-click returns to
 * automatic (D47).
 */
@Composable
private fun TopicGrip(modifier: Modifier, startWidth: () -> Dp, onWidth: (Dp?) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val currentStart by rememberUpdatedState(startWidth)
    val currentOnWidth by rememberUpdatedState(onWidth)
    Tooltip("Drag to set the Topic width · double-click for automatic", modifier) {
        Box(
            Modifier.width(8.dp).height(18.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                .onGloballyPositioned { coordinates = it }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentOnWidth(null) }) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val x0 = coordinates?.localToRoot(down.position)?.x ?: return@awaitEachGesture
                        val w0 = currentStart()
                        var change: PointerInputChange? = down
                        while (change != null && change.pressed) {
                            coordinates?.localToRoot(change.position)?.x?.let { x ->
                                val dx = x - x0
                                if (!dragging && abs(dx) > viewConfiguration.touchSlop) dragging = true
                                if (dragging) {
                                    currentOnWidth(w0 + dx.toDp())
                                    change.consume()
                                }
                            }
                            change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        }
                        dragging = false
                    }
                }
                .testTag("columns:grip"),
            contentAlignment = Alignment.Center,
        ) {
            // Always visible, so the edge reads as draggable before it is hovered.
            val active = hovered || dragging
            Box(
                Modifier.width(if (active) 2.dp else 1.dp).fillMaxHeight()
                    .background(if (active) Tokens.accent else Tokens.faint)
                    .testTag("columns:grip-line"),
            )
        }
    }
}
