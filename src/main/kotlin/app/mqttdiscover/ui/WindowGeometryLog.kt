package app.mqttdiscover.ui

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import org.jboss.logging.Logger
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.RootPaneContainer

/** One screen as AWT sees it, in user-space units: its bounds, the part without the taskbar, and its display scale. */
data class ScreenGeometry(val id: String, val bounds: Rectangle, val workArea: Rectangle, val scale: Double)

/** The window as Windows itself reports it: its rectangle in physical pixels and its DPI (96 = 100 %). */
data class NativeWindowRect(val bounds: Rectangle, val dpi: Int)

/**
 * Diagnostic for a window that grows behind the taskbar after being dragged from the laptop to an external monitor
 * (reported 2026-12-25, cause not known yet). Logs the window as AWT and as Windows see it, with its screen, when the
 * window reaches another screen and whenever its size or maximized state changes. Geometry only, never content.
 */
object WindowGeometryLog {
    /** Windows puts a maximized window's invisible resize border this far beyond the usable area. */
    private const val BORDER_TOLERANCE = 16

    internal fun exceedsWorkArea(window: Rectangle, workArea: Rectangle): Boolean {
        val allowed = Rectangle(workArea).apply { grow(BORDER_TOLERANCE, BORDER_TOLERANCE) }
        return !allowed.contains(window)
    }

    /** Past [workArea], counted only while the window is on one screen: dragging it across two is not a finding. */
    internal fun pastUsableArea(window: Rectangle, workArea: Rectangle, allWorkAreas: List<Rectangle>): Boolean =
        allWorkAreas.count { it.intersects(window) } <= 1 && exceedsWorkArea(window, workArea)

    internal fun describe(
        window: Rectangle,
        maximized: Boolean,
        screen: ScreenGeometry,
        native: NativeWindowRect?,
        content: Dimension? = null,
        insets: Insets? = null,
    ): String = "window ${size(window)}, ${if (maximized) "maximized" else "normal"}; " +
        content?.let { "content ${it.width}x${it.height}, " }.orEmpty() +
        insets?.let { "insets top ${it.top} left ${it.left} bottom ${it.bottom} right ${it.right}; " }.orEmpty() +
        "screen ${screen.id} ${size(screen.bounds)}, " +
        "usable ${size(screen.workArea)}, scale ${screen.scale}" +
        native?.let { "; Windows ${size(it.bounds)}, dpi ${it.dpi}" }.orEmpty()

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

    private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Suppress("FunctionName", "ktlint:standard:function-naming")
    private interface User32Dpi : Library {
        fun GetDpiForWindow(hwnd: WinDef.HWND): Int
    }

    private fun nativeRect(window: Window): NativeWindowRect? {
        if (!isWindows) return null
        return runCatching {
            val hwnd = WinDef.HWND(Native.getWindowPointer(window))
            val rect = WinDef.RECT()
            User32.INSTANCE.GetWindowRect(hwnd, rect)
            val dpi = Native.load("user32", User32Dpi::class.java).GetDpiForWindow(hwnd)
            NativeWindowRect(rect.toRectangle(), dpi)
        }.getOrNull()
    }

    internal enum class Reason(val text: String) {
        SCREEN("Window on screen"),
        RESIZED("Window resized"),
        CONTENT("Content resized"),
        PAST_EDGE("Window runs past the usable area"),
    }

    internal fun headline(reason: Reason, pastEdge: Boolean): String =
        if (pastEdge && reason != Reason.PAST_EDGE) "${reason.text} (past the usable area)" else reason.text

    /** The area Compose lays the UI out in: the frame's content pane. */
    private fun contentSize(window: Window): Dimension? = (window as? RootPaneContainer)?.contentPane?.size

    /** Starts logging [window]'s geometry; the first line records the screen it opens on. */
    fun attach(window: Window) {
        var lastScreen: ScreenGeometry? = null
        var lastState: Pair<Dimension, Boolean>? = null
        var lastContent: Dimension? = null
        var lastPastEdge = false
        fun check() {
            // A failed lookup must never break the window; this is only a diagnostic.
            runCatching {
                val screen = screenOf(window.graphicsConfiguration)
                val bounds = window.bounds
                val maximized = (window as? Frame)?.let { it.extendedState and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH } ?: false
                val state = bounds.size to maximized
                val areas = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
                    screenOf(it.defaultConfiguration).workArea
                }
                val pastEdge = pastUsableArea(bounds, screen.workArea, areas)
                val content = contentSize(window)
                val reason = when {
                    screen != lastScreen -> Reason.SCREEN
                    state != lastState -> Reason.RESIZED
                    content != lastContent -> Reason.CONTENT
                    pastEdge && !lastPastEdge -> Reason.PAST_EDGE
                    else -> null
                }
                lastScreen = screen
                lastState = state
                lastContent = content
                lastPastEdge = pastEdge
                if (reason != null) {
                    LOG.infof(
                        "%s: %s",
                        headline(reason, pastEdge),
                        describe(bounds, maximized, screen, nativeRect(window), content, window.insets),
                    )
                }
            }.onFailure { LOG.debugf(it, "Could not read the window geometry") }
        }
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) = check()

            override fun componentResized(e: ComponentEvent) = check()
        }
        window.addComponentListener(listener)
        // The content pane is laid out after the frame resizes; its own event logs the size the UI really gets.
        (window as? RootPaneContainer)?.contentPane?.addComponentListener(listener)
        (window as? Frame)?.addWindowStateListener { check() }
        check()
    }

    private val LOG: Logger = Logger.getLogger("app.mqttdiscover.ui.WindowGeometryLog")
}
