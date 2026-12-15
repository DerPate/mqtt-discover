package app.mqttdiscover.ui.tour

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class TourCardPlacementTest {
    private val window = IntSize(1366, 700)
    private val card = IntSize(330, 160)

    private fun place(target: IntRect) = cardPosition(target, card, window, gap = 12, inset = 24, margin = 8)

    @Test
    fun `below the target when it fits`() {
        assertEquals(IntOffset(24, 52), place(IntRect(0, 0, 1366, 40)))
    }

    @Test
    fun `above the target when below does not fit`() {
        assertEquals(IntOffset(24, 670 - 12 - 160), place(IntRect(0, 670, 1366, 700)))
    }

    @Test
    fun `beside a tall target, right first`() {
        assertEquals(IntOffset(780 + 12, 80 + 24), place(IntRect(0, 80, 780, 680)))
    }

    @Test
    fun `left of a tall target at the right edge`() {
        assertEquals(IntOffset(780 - 12 - 330, 80 + 24), place(IntRect(780, 80, 1366, 680)))
    }

    @Test
    fun `clamped inside the window when nothing fits`() {
        val p = place(IntRect(0, 0, 1366, 700))
        assertEquals(IntOffset((1366 - 330) / 2, 24), p)
    }
}
