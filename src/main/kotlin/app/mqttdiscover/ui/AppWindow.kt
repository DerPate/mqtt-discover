package app.mqttdiscover.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.TourStop
import app.mqttdiscover.ui.tour.tourTarget
import java.awt.Cursor

/** Each pane keeps its minimum width; in a window too narrow for both, the splitter can still reach the middle. */
private const val HALF = 0.5f

/** Height of the window's content area; a short window starts the metadata as one line (D44). Unspecified outside the frame. */
val LocalAppContentHeight = compositionLocalOf { Dp.Unspecified }

/** Width of the window's content area; a wide window gives payload rows a larger minimum (D50). Unspecified outside the frame. */
val LocalAppContentWidth = compositionLocalOf { Dp.Unspecified }

/** Workspace frame from spec §14: top bar, subscription strip, tree | right pane split, status strip. */
@Composable
fun AppWindowContent(
    topBar: @Composable () -> Unit,
    subscriptions: @Composable () -> Unit,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
    status: @Composable BoxScope.() -> Unit,
    initialTreeFraction: Float = 0.56f,
    onTreeFractionChange: (Float) -> Unit = {},
    /** The tree folded to its rail (D44); selection and expansion live in the state owner and are kept. */
    treeFolded: Boolean = false,
    onUnfoldTree: () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAppContentHeight provides maxHeight, LocalAppContentWidth provides maxWidth) {
            Frame(topBar, subscriptions, left, right, status, initialTreeFraction, onTreeFractionChange, treeFolded, onUnfoldTree)
        }
    }
}

@Composable
private fun Frame(
    topBar: @Composable () -> Unit,
    subscriptions: @Composable () -> Unit,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
    status: @Composable BoxScope.() -> Unit,
    initialTreeFraction: Float,
    onTreeFractionChange: (Float) -> Unit,
    treeFolded: Boolean,
    onUnfoldTree: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Tokens.bg)) {
        Box(Modifier.fillMaxWidth().background(Tokens.panel).tourTarget(TourStop.CONNECTION)) { topBar() }
        HorizontalDivider(color = Tokens.line)
        Box(Modifier.fillMaxWidth().tourTarget(TourStop.SUBSCRIPTIONS)) { subscriptions() }
        HorizontalDivider(color = Tokens.line)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val total = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            var fraction by remember { mutableFloatStateOf(initialTreeFraction) }
            val density = LocalDensity.current
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Row(Modifier.fillMaxSize()) {
                if (treeFolded) {
                    Box(Modifier.tourTarget(TourStop.TREE)) { Rail("Topics", "tree:rail", "Show topic tree", onUnfoldTree) }
                    VerticalDivider(color = Tokens.line)
                    Box(Modifier.weight(1f).fillMaxHeight().tourTarget(TourStop.INSPECT, TourStop.PUBLISH)) { right() }
                    return@Row
                }
                Box(Modifier.width(with(density) { (total * fraction).toDp() }).fillMaxHeight().tourTarget(TourStop.TREE)) { left() }
                Box(
                    Modifier.width(5.dp).fillMaxHeight().testTag("splitter")
                        .background(if (hovered) Tokens.accent else Tokens.line)
                        .hoverable(interaction)
                        .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = rememberDraggableState { delta ->
                                val minFraction = with(density) { 320.dp.toPx() } / total
                                val maxFraction = 1f - with(density) { 380.dp.toPx() } / total
                                fraction =
                                    (fraction + delta / total).coerceIn(minFraction.coerceAtMost(HALF), maxFraction.coerceAtLeast(HALF))
                            },
                            onDragStopped = { onTreeFractionChange(fraction) },
                        ),
                )
                Box(Modifier.weight(1f).fillMaxHeight().tourTarget(TourStop.INSPECT, TourStop.PUBLISH)) { right() }
            }
        }
        HorizontalDivider(color = Tokens.line)
        Box(Modifier.fillMaxWidth().height(26.dp).background(Tokens.panel).tourTarget(TourStop.STATUS)) { status() }
    }
}
