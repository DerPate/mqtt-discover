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
}
