package app.mqttdiscover.ui.tree

import kotlin.test.Test
import kotlin.test.assertEquals

class AgeFormatTest {
    private val Int.ms get() = this * 1_000_000L
    private val Int.s get() = this * 1_000_000_000L
    private val Int.min get() = this * 60.s
    private val Int.h get() = this * 60.min

    @Test
    fun `age format matches mockup`() {
        assertEquals("0.3s", AgeFormat.format(300.ms))
        assertEquals("12s", AgeFormat.format(12.s))
        assertEquals("4m", AgeFormat.format(4.min))
        assertEquals("2h", AgeFormat.format(2.h))
        assertEquals(1f, AgeFormat.activityAlpha(0))
        assertEquals(0f, AgeFormat.activityAlpha(2_500.ms))
        assertEquals(0.5f, AgeFormat.activityAlpha(1_250.ms), 0.001f)
    }

    @Test
    fun `negative age from a reordered clock reads as now`() {
        assertEquals("0.0s", AgeFormat.format(-5.ms))
        assertEquals(1f, AgeFormat.activityAlpha(-5.ms))
    }
}
