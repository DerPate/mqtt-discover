package app.mqttdiscover.ui.tree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TreeSelectionTest {
    private val visible = listOf("a", "b", "c", "d", "e")
    private val s = TreeSelection()

    @Test
    fun `plain click selects one row and moves the anchor`() {
        s.click("b", ctrl = false, shift = false, visible)
        s.click("c", ctrl = false, shift = false, visible)
        assertEquals(setOf("c"), s.selected)
        assertEquals("c", s.anchor)
    }

    @Test
    fun `ctrl click toggles and the anchor follows the clicked row`() {
        s.click("a", ctrl = false, shift = false, visible)
        s.click("c", ctrl = true, shift = false, visible)
        assertEquals(setOf("a", "c"), s.selected)
        assertEquals("c", s.anchor)
        s.click("a", ctrl = true, shift = false, visible)
        assertEquals(setOf("c"), s.selected)
        assertEquals("a", s.anchor)
    }

    @Test
    fun `shift click selects the visible range and keeps the anchor`() {
        s.click("b", ctrl = false, shift = false, visible)
        s.click("d", ctrl = false, shift = true, visible)
        assertEquals(setOf("b", "c", "d"), s.selected)
        assertEquals("b", s.anchor)
        s.click("a", ctrl = false, shift = true, visible)
        assertEquals(setOf("a", "b"), s.selected)
    }

    @Test
    fun `shift click without an anchor selects one row`() {
        s.click("c", ctrl = false, shift = true, visible)
        assertEquals(setOf("c"), s.selected)
        assertEquals("c", s.anchor)
    }

    @Test
    fun `right click on an unselected row selects it alone`() {
        s.click("a", ctrl = false, shift = false, visible)
        s.click("b", ctrl = true, shift = false, visible)
        s.rightClick("d")
        assertEquals(setOf("d"), s.selected)
        assertEquals("d", s.anchor)
    }

    @Test
    fun `right click on a selected row keeps the selection`() {
        s.click("a", ctrl = false, shift = false, visible)
        s.click("b", ctrl = true, shift = false, visible)
        s.rightClick("a")
        assertEquals(setOf("a", "b"), s.selected)
        assertEquals("b", s.anchor)
    }

    @Test
    fun `reduce to anchor and clear`() {
        s.click("a", ctrl = false, shift = false, visible)
        s.click("c", ctrl = true, shift = false, visible)
        s.reduceToAnchor()
        assertEquals(setOf("c"), s.selected)
        s.clear()
        assertEquals(emptySet<String>(), s.selected)
        assertNull(s.anchor)
    }
}
