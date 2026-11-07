package app.mqttdiscover.ui

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import java.awt.GraphicsEnvironment

val DEFAULT_WINDOW_SIZE = DpSize(1600.dp, 900.dp)

/**
 * The size the main window opens with: the saved size, or [DEFAULT_WINDOW_SIZE], shrunk to fit [screen].
 * A size saved on a larger monitor or at a lower display scale would otherwise run past the screen edge.
 */
fun initialWindowSize(saved: DpSize?, screen: DpSize): DpSize {
    val wanted = saved ?: DEFAULT_WINDOW_SIZE
    return DpSize(min(wanted.width, screen.width), min(wanted.height, screen.height))
}

/**
 * Usable area of the primary screen (without the taskbar) in AWT user-space units,
 * which match Compose dp on Windows and macOS display scaling.
 */
fun primaryScreenArea(): DpSize {
    val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    return DpSize(bounds.width.dp, bounds.height.dp)
}
