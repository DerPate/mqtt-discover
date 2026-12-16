package app.mqttdiscover.ui

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Window

val DEFAULT_WINDOW_SIZE = DpSize(1600.dp, 900.dp)

/** The smallest window the layout is designed for (D44); below it the window can't be resized. */
val MIN_WINDOW_SIZE = DpSize(960.dp, 600.dp)

/**
 * The size the main window opens with: the saved size, or [DEFAULT_WINDOW_SIZE], raised to [MIN_WINDOW_SIZE] and shrunk
 * to fit [screen]; the screen wins over the minimum.
 * A size saved on a larger monitor or at a lower display scale would otherwise run past the screen edge.
 */
fun initialWindowSize(saved: DpSize?, screen: DpSize): DpSize {
    val wanted = saved ?: DEFAULT_WINDOW_SIZE
    return DpSize(
        min(max(wanted.width, MIN_WINDOW_SIZE.width), screen.width),
        min(max(wanted.height, MIN_WINDOW_SIZE.height), screen.height),
    )
}

/** A dialog's [wanted] size shrunk to the usable [screen] area (D44): the profiles dialog is taller than a 1366×768 work area. */
fun dialogSize(wanted: DpSize, screen: DpSize? = screenAreaOrNull()): DpSize =
    if (screen == null) wanted else DpSize(min(wanted.width, screen.width), min(wanted.height, screen.height))

/** Null without a display (headless tests), where there is no work area to fit. */
private fun screenAreaOrNull(): DpSize? = if (GraphicsEnvironment.isHeadless()) null else primaryScreenArea()

/**
 * Usable area of the primary screen (without the taskbar) in AWT user-space units,
 * which match Compose dp on Windows and macOS display scaling.
 */
fun primaryScreenArea(): DpSize {
    val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(bounds.width.dp, bounds.height.dp)
}

/** [MIN_WINDOW_SIZE], but never larger than the usable [screen]: a short work area wins, as in [initialWindowSize]. */
fun minimumWindowSize(screen: DpSize): DpSize = DpSize(min(MIN_WINDOW_SIZE.width, screen.width), min(MIN_WINDOW_SIZE.height, screen.height))

/** Stops resizing below [minimumWindowSize]; AWT user-space units match dp (see [primaryScreenArea]). */
fun Window.applyMinimumSize() {
    val size = minimumWindowSize(primaryScreenArea())
    minimumSize = Dimension(size.width.value.toInt(), size.height.value.toInt())
}
