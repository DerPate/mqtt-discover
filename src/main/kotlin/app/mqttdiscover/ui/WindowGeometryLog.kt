package app.mqttdiscover.ui

import org.jboss.logging.Logger
import java.awt.GraphicsConfiguration
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/** One screen as AWT sees it, in user-space units: its bounds, the part without the taskbar, and its display scale. */
data class ScreenGeometry(val id: String, val bounds: Rectangle, val workArea: Rectangle, val scale: Double)

/**
 * Diagnostic for a window that grows past the taskbar after being dragged to a monitor with another display scale
 * (reported 2026-12-25, cause not known yet). Logs the window and screen geometry when the window reaches another
 * screen, and whenever it runs past its screen's usable area. Geometry only, never content.
 */
object WindowGeometryLog {
    /** Windows puts a maximized window's invisible resize border this far beyond the usable area. */
    private const val BORDER_TOLERANCE = 16

    internal fun exceedsWorkArea(window: Rectangle, workArea: Rectangle): Boolean {
        val allowed = Rectangle(workArea).apply { grow(BORDER_TOLERANCE, BORDER_TOLERANCE) }
        return !allowed.contains(window)
    }

    internal fun describe(window: Rectangle, screen: ScreenGeometry): String =
        "window ${size(window)}; screen ${screen.id} ${size(screen.bounds)}, usable ${size(screen.workArea)}, scale ${screen.scale}"

    private fun size(r: Rectangle) = "${r.width}x${r.height} at (${r.x},${r.y})"

    private fun screenOf(gc: GraphicsConfiguration): ScreenGeometry {
        val bounds = gc.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        val work = Rectangle(
            bounds.x + insets.left,
            bounds.y + insets.top,
            bounds.width - insets.left - insets.right,
            bounds.height - insets.top - insets.bottom,
        )
        return ScreenGeometry(gc.device.iDstring, bounds, work, gc.defaultTransform.scaleX)
    }

    /** Starts logging [window]'s geometry; the first line records the screen it opens on. */
    fun attach(window: Window) {
        var lastScreen: ScreenGeometry? = null
        var lastPastEdge: String? = null
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) = check()

            override fun componentResized(e: ComponentEvent) = check()

            private fun check() {
                // A failed lookup must never break the window; this is only a diagnostic.
                runCatching {
                    val screen = screenOf(window.graphicsConfiguration)
                    val bounds = window.bounds
                    if (screen != lastScreen) {
                        lastScreen = screen
                        LOG.infof("Window on screen: %s", describe(bounds, screen))
                    }
                    val pastEdge = describe(bounds, screen).takeIf { exceedsWorkArea(bounds, screen.workArea) }
                    if (pastEdge != null && pastEdge != lastPastEdge) LOG.infof("Window runs past the usable area: %s", pastEdge)
                    lastPastEdge = pastEdge
                }.onFailure { LOG.debugf(it, "Could not read the window geometry") }
            }
        }
        window.addComponentListener(listener)
        listener.componentMoved(ComponentEvent(window, ComponentEvent.COMPONENT_MOVED))
    }

    private val LOG: Logger = Logger.getLogger("app.mqttdiscover.ui.WindowGeometryLog")
}
