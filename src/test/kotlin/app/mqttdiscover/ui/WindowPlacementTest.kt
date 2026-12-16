package app.mqttdiscover.ui

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowPlacementTest {
    private val fullHdAt125 = DpSize(1536.dp, 912.dp)

    @Test
    fun `a saved size that fits the screen is kept`() {
        assertEquals(DpSize(1200.dp, 800.dp), initialWindowSize(DpSize(1200.dp, 800.dp), fullHdAt125))
    }

    @Test
    fun `a saved size larger than the screen is shrunk to the screen`() {
        assertEquals(DpSize(1536.dp, 912.dp), initialWindowSize(DpSize(1937.dp, 1157.dp), fullHdAt125))
    }

    @Test
    fun `the default size is shrunk on a small screen`() {
        assertEquals(DpSize(1536.dp, 900.dp), initialWindowSize(null, fullHdAt125))
        assertEquals(DEFAULT_WINDOW_SIZE, initialWindowSize(null, DpSize(2560.dp, 1400.dp)))
    }

    @Test
    fun `a saved size below the minimum is raised to the minimum`() {
        assertEquals(MIN_WINDOW_SIZE, initialWindowSize(DpSize(400.dp, 300.dp), fullHdAt125))
        assertEquals(DpSize(960.dp, 600.dp), MIN_WINDOW_SIZE)
    }

    @Test
    fun `a screen smaller than the minimum still wins`() {
        assertEquals(DpSize(900.dp, 560.dp), initialWindowSize(null, DpSize(900.dp, 560.dp)))
    }

    @Test
    fun `a dialog taller than the screen is clamped to it`() {
        assertEquals(DpSize(900.dp, 728.dp), dialogSize(DpSize(900.dp, 760.dp), DpSize(1366.dp, 728.dp)))
        assertEquals(DpSize(640.dp, 520.dp), dialogSize(DpSize(640.dp, 520.dp), DpSize(1366.dp, 728.dp)))
    }

    @Test
    fun `the minimum size never exceeds a short screen`() {
        assertEquals(MIN_WINDOW_SIZE, minimumWindowSize(fullHdAt125))
        assertEquals(DpSize(960.dp, 590.dp), minimumWindowSize(DpSize(1097.dp, 590.dp)))
    }
}
