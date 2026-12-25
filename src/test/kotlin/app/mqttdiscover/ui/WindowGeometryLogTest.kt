package app.mqttdiscover.ui

import java.awt.Dimension
import java.awt.Insets
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowGeometryLogTest {
    // A 4K monitor at 150 % to the right of a laptop: 2560×1440 user units, taskbar 48 high.
    private val external = ScreenGeometry(
        id = "\\Display2",
        bounds = Rectangle(1536, 0, 2560, 1440),
        workArea = Rectangle(1536, 0, 2560, 1392),
        scale = 1.5,
    )

    @Test
    fun `a window inside the usable area does not run past it`() {
        assertFalse(WindowGeometryLog.exceedsWorkArea(Rectangle(1700, 100, 1600, 900), external.workArea))
    }

    @Test
    fun `a window reaching behind the taskbar runs past the usable area`() {
        assertTrue(WindowGeometryLog.exceedsWorkArea(Rectangle(1536, 0, 2560, 1449), external.workArea))
    }

    @Test
    fun `the invisible resize border of a maximized window is not counted`() {
        // Windows places a maximized window 8 units beyond each edge of the usable area.
        assertFalse(WindowGeometryLog.exceedsWorkArea(Rectangle(1528, -8, 2576, 1408), external.workArea))
    }

    @Test
    fun `the description names the window, the screen, its usable area and scale`() {
        assertEquals(
            "window 2560x1449 at (1536,0), normal; screen \\Display2 2560x1440 at (1536,0), usable 2560x1392 at (1536,0), scale 1.5",
            WindowGeometryLog.describe(Rectangle(1536, 0, 2560, 1449), maximized = false, external, native = null),
        )
    }

    @Test
    fun `the description adds what Windows reports for the window in physical pixels`() {
        assertEquals(
            "window 1536x792 at (1920,151), maximized; screen \\Display2 2560x1440 at (1536,0), usable 2560x1392 at (1536,0), " +
                "scale 1.5; Windows 3840x2100 at (1920,0), dpi 120",
            WindowGeometryLog.describe(
                Rectangle(1920, 151, 1536, 792),
                maximized = true,
                external,
                native = NativeWindowRect(Rectangle(1920, 0, 3840, 2100), dpi = 120),
            ),
        )
    }

    @Test
    fun `the description adds the content area and the frame insets`() {
        assertEquals(
            "window 3086x1694 at (1913,-7), maximized; content 3072x1680, insets top 7 left 7 bottom 7 right 7; " +
                "screen \\Display2 2560x1440 at (1536,0), usable 2560x1392 at (1536,0), scale 1.5",
            WindowGeometryLog.describe(
                Rectangle(1913, -7, 3086, 1694),
                maximized = true,
                external,
                native = null,
                content = Dimension(3072, 1680),
                insets = Insets(7, 7, 7, 7),
            ),
        )
    }

    @Test
    fun `a headline says past the usable area once`() {
        assertEquals("Window runs past the usable area", WindowGeometryLog.headline(WindowGeometryLog.Reason.PAST_EDGE, pastEdge = true))
        assertEquals("Window resized (past the usable area)", WindowGeometryLog.headline(WindowGeometryLog.Reason.RESIZED, pastEdge = true))
        assertEquals("Window on screen", WindowGeometryLog.headline(WindowGeometryLog.Reason.SCREEN, pastEdge = false))
        assertEquals("Content resized", WindowGeometryLog.headline(WindowGeometryLog.Reason.CONTENT, pastEdge = false))
    }

    @Test
    fun `a window over two screens is checked only once it is on one`() {
        val laptop = Rectangle(0, 0, 1536, 912)
        assertFalse(WindowGeometryLog.pastUsableArea(Rectangle(1166, 151, 1536, 792), external.workArea, listOf(laptop, external.workArea)))
        assertTrue(WindowGeometryLog.pastUsableArea(Rectangle(1920, 0, 3072, 1728), external.workArea, listOf(laptop, external.workArea)))
    }
}
