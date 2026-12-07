package app.mqttdiscover.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DisplayScaleTest {
    private val gnomeXrdb = "Xcursor.size:\t24\nXcursor.theme:\tAdwaita\nXft.antialias:\t1\nXft.dpi:\t192\nXft.hinting:\t1\n"

    @Test
    fun `GNOME XWayland native scaling at Xft dpi 192 gives scale 2`() {
        assertEquals("2", DisplayScale.uiScale("Linux", emptyMap(), null) { gnomeXrdb })
    }

    @Test
    fun `scale follows the X11 integer truncation`() {
        assertEquals("3", DisplayScale.uiScale("Linux", emptyMap(), null) { "Xft.dpi:\t300\n" })
        assertNull(DisplayScale.uiScale("Linux", emptyMap(), null) { "Xft.dpi:\t144\n" })
    }

    @Test
    fun `no scale at 96 dpi, without Xft dpi or without xrdb`() {
        assertNull(DisplayScale.uiScale("Linux", emptyMap(), null) { "Xft.dpi:\t96\n" })
        assertNull(DisplayScale.uiScale("Linux", emptyMap(), null) { "Xcursor.size:\t24\n" })
        assertNull(DisplayScale.uiScale("Linux", emptyMap(), null) { null })
    }

    @Test
    fun `an explicit GDK_SCALE or uiScale wins and xrdb is not run`() {
        val fail: () -> String? = { error("xrdb must not run") }
        assertNull(DisplayScale.uiScale("Linux", mapOf("GDK_SCALE" to "1"), null, fail))
        assertNull(DisplayScale.uiScale("Linux", emptyMap(), "1.5", fail))
    }

    @Test
    fun `other systems scale on their own`() {
        assertNull(DisplayScale.uiScale("Windows 11", emptyMap(), null) { error("xrdb must not run") })
    }
}
