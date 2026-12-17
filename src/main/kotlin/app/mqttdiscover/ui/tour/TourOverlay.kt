package app.mqttdiscover.ui.tour

import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.sp
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.about.Link
import app.mqttdiscover.ui.theme.Tokens
import com.svenjacobs.reveal.Reveal
import com.svenjacobs.reveal.RevealShape
import com.svenjacobs.reveal.RevealState
import com.svenjacobs.reveal.effect.dim.DimRevealOverlayEffect
import com.svenjacobs.reveal.rememberRevealState
import com.svenjacobs.reveal.revealable

const val TOUR_KEYS_TAG = "tour-keys"
private const val CARD_TAG = "tour-card"

/** Where each stop's region is in the window, for placing the card; Reveal keeps its own copy for the spotlight. */
class TourTargets internal constructor(internal val reveal: RevealState) {
    internal val bounds = mutableStateMapOf<Any, IntRect>()
}

/** A second region of [stop], spotlighted with it: the columns stop's menu, which is a popup of its own (D47). */
internal data class TourPart(val stop: TourStop)

val LocalTourTargets: ProvidableCompositionLocal<TourTargets?> = staticCompositionLocalOf { null }

/** The window's tour, for starting it from About. */
val LocalTourController: ProvidableCompositionLocal<TourController?> = staticCompositionLocalOf { null }

/** Marks the region the tour spotlights for [stops]; does nothing outside a [TourOverlay]. */
@Composable
fun Modifier.tourTarget(vararg stops: TourStop): Modifier = tourRegion(stops.toList())

/**
 * Marks a second region the tour spotlights together with [stop]'s own. Inside a popup this still lines up: a popup's
 * root coordinates are window coordinates.
 */
@Composable
fun Modifier.tourTargetPart(stop: TourStop): Modifier = tourRegion(listOf(TourPart(stop)))

@Composable
private fun Modifier.tourRegion(keys: List<Any>): Modifier {
    val targets = LocalTourTargets.current ?: return this
    // A region that leaves (the menu closing) is no longer one to reveal or to place the card beside.
    DisposableEffect(targets, keys) { onDispose { keys.forEach(targets.bounds::remove) } }
    return this
        .onGloballyPositioned { c -> keys.forEach { targets.bounds[it] = c.boundsInWindow().roundToIntRect() } }
        .revealable(
            keys = keys,
            state = targets.reveal,
            shape = RevealShape.RoundRect(6.dp),
            padding = PaddingValues(4.dp),
            borderStroke = BorderStroke(2.dp, Tokens.accent),
        )
}

/**
 * Dims [content] and spotlights the region of [controller]'s current stop, with its card beside it (D45, mockup).
 * Reveal's overlay window on desktop never takes focus, so the keys are read here, in front of the content.
 */
@Composable
fun TourOverlay(controller: TourController, content: @Composable () -> Unit) {
    val revealState = rememberRevealState()
    val targets = remember(revealState) { TourTargets(revealState) }
    var area by remember { mutableStateOf(IntRect.Zero) }
    val focus = remember { FocusRequester() }
    val step = controller.step

    // A part (the columns menu) can appear a frame after its stop, so the reveal runs again once it is there.
    val part = step?.let(::TourPart)
    val partShown = part != null && targets.bounds.containsKey(part)
    LaunchedEffect(step, partShown) {
        when {
            step == null -> revealState.hide()

            (partShown && revealState.tryReveal(listOf(step, part))) || revealState.tryReveal(step) -> focus.requestFocus()

            // A stop whose region is not on screen is passed over rather than leaving a tour with no card.
            controller.isLast -> controller.done()

            else -> controller.next()
        }
    }

    Reveal(
        revealState = revealState,
        overlayEffect = remember {
            DimRevealOverlayEffect(tween(TOUR_FADE_MILLIS), Color.Black.copy(alpha = 0.6f), tween(TOUR_FADE_MILLIS))
        },
        overlayContent = { key ->
            if (key is TourStop && key == controller.step) {
                val own = targets.bounds[key] ?: area
                val part = targets.bounds[TourPart(key)]
                CardPlacement(if (part == null) own else own.union(part), area) { TourCard(controller) }
            }
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { area = it.boundsInWindow().roundToIntRect() }
                .testTag(TOUR_KEYS_TAG)
                // While the tour runs it takes every key, Tab included: the dim layer stops the mouse, and nothing typed may
                // reach the controls underneath (a live broker's Send or Subscribe).
                .onPreviewKeyEvent { e ->
                    if (controller.running && e.type == KeyEventType.KeyDown) controller.onKey(e.key)
                    controller.running
                }
                .focusRequester(focus)
                .focusable(enabled = controller.running),
        ) {
            CompositionLocalProvider(LocalTourTargets provides targets, LocalTourController provides controller) { content() }
        }
    }
}

private fun TourController.onKey(key: Key) {
    when (key) {
        Key.Escape -> skip()
        Key.DirectionRight -> next()
        Key.DirectionLeft -> back()
    }
}

/** Places the card by [cardPosition] inside [area]; both rectangles are in window coordinates, as is the overlay. */
@Composable
private fun CardPlacement(target: IntRect, area: IntRect, card: @Composable () -> Unit) {
    Layout(card, Modifier.fillMaxSize()) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val inArea = target.translate(-area.left, -area.top)
        val p = cardPosition(
            inArea,
            IntSize(placeable.width, placeable.height),
            area.size,
            gap = 12.dp.roundToPx(),
            inset = 24.dp.roundToPx(),
            margin = 8.dp.roundToPx(),
        )
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(p.x + area.left, p.y + area.top) }
    }
}

/**
 * The mockup's placement: below [target], else above, else right, else left, else over it; then kept [margin]
 * inside [space]. All values are pixels relative to [space].
 */
internal fun cardPosition(target: IntRect, card: IntSize, space: IntSize, gap: Int, inset: Int, margin: Int): IntOffset {
    val raw = when {
        target.bottom + gap + card.height <= space.height - margin -> IntOffset(target.left + inset, target.bottom + gap)
        target.top - gap - card.height >= margin -> IntOffset(target.left + inset, target.top - gap - card.height)
        target.right + gap + card.width <= space.width - margin -> IntOffset(target.right + gap, target.top + inset)
        target.left - gap - card.width >= margin -> IntOffset(target.left - gap - card.width, target.top + inset)
        else -> IntOffset(target.left + target.width / 2 - card.width / 2, target.top + inset)
    }
    return IntOffset(
        raw.x.coerceIn(margin, (space.width - card.width - margin).coerceAtLeast(margin)),
        raw.y.coerceIn(margin, (space.height - card.height - margin).coerceAtLeast(margin)),
    )
}

@Composable
private fun TourCard(controller: TourController) {
    val stop = controller.step ?: return
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier
            .testTag(CARD_TAG)
            .width(360.dp)
            .background(Tokens.panel, shape)
            .border(1.dp, CARD_BORDER, shape)
            .padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 10.dp),
    ) {
        Text(
            "Step ${controller.index + 1} of ${TourController.STOPS.size}",
            color = Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
        )
        Text(
            stop.title,
            color = Tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
        )
        Text(
            stop.text,
            color = Tokens.muted,
            fontSize = Tokens.uiSize,
            lineHeight = 19.5.sp,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Dots(controller.index)
            Spacer(Modifier.weight(1f))
            if (!controller.isLast) Link("Skip tour", controller::skip)
            ToolButton("Back", controller::back, enabled = controller.index > 0)
            when {
                !controller.isLast -> ToolButton("Next", controller::next, primary = true)

                controller.origin == TourOrigin.WELCOME -> {
                    ToolButton("Done", controller::done)
                    ToolButton("Create a profile", controller::createProfile, primary = true)
                }

                else -> ToolButton("Done", controller::done, primary = true)
            }
        }
    }
}

@Composable
private fun Dots(current: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(TourController.STOPS.size) {
            Box(Modifier.size(6.dp).background(if (it == current) Tokens.accent else Tokens.line, CircleShape))
        }
    }
}

private const val TOUR_FADE_MILLIS = 200

// The mockup's border for floating cards and dialogs.
private val CARD_BORDER = Color(0xFF4E5157)

private fun IntRect.union(other: IntRect) =
    IntRect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
