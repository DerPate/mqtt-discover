package app.mqttdiscover.ui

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
            "window 2560x1449 at (1536,0); screen \\Display2 2560x1440 at (1536,0), usable 2560x1392 at (1536,0), scale 1.5",
            WindowGeometryLog.describe(Rectangle(1536, 0, 2560, 1449), external),
        )
    }
}
