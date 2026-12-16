package app.mqttdiscover.ui.tree

import androidx.compose.ui.unit.dp
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class TreeColumnsTest {
    private fun at(pane: Int, layout: TreeLayout = TreeLayout(), counts: CountWidths = CountWidths()) =
        TreeColumns.layout(pane.dp, counts, layout)

    @Test
    fun `with automatic width Payload, Topics and Messages give way when they no longer fit next to 170 dp of Topic`() {
        // Inner width = pane - 20 dp; 170 + (58 + 10) + (76 + 10) + (58 + 10) = 392, the preview adds 120 + 10.
        assertEquals(VisibleColumns.ALL, at(542).visible)
        assertEquals(null, at(542).visible.hiddenLabel)
        assertEquals(null, at(542).topicWidth)
        assertEquals("Hidden: Payload", at(541).visible.hiddenLabel)
        assertEquals("Hidden: Payload", at(412).visible.hiddenLabel)
        assertEquals("Hidden: Payload · Topics", at(411).visible.hiddenLabel)
        assertEquals("Hidden: Payload · Topics", at(344).visible.hiddenLabel)
        assertEquals("Hidden: Payload · Topics · Messages", at(343).visible.hiddenLabel)
    }

    @Test
    fun `a set Topic width leaves room for the preview`() {
        val l = at(540, TreeLayout(topicWidthDp = 120))
        assertEquals(VisibleColumns.ALL, l.visible)
        assertEquals(120.dp, l.topicWidth)
    }

    @Test
    fun `switched-off columns are named with off and free their width`() {
        val l = at(540, TreeLayout(off = setOf(TreeColumn.TOPICS, TreeColumn.LAST)))
        assertEquals("Hidden: Topics (off) · Last (off)", l.visible.hiddenLabel)
        assertEquals(true, l.visible.preview)
        assertEquals(false, l.visible.last)
        val none = at(900, TreeLayout(off = TreeColumn.entries.toSet()))
        assertEquals("Hidden: Payload (off) · Topics (off) · Messages (off) · Last (off)", none.visible.hiddenLabel)
    }

    @Test
    fun `wider count columns move the limits`() {
        assertEquals("Hidden: Payload", at(552, counts = CountWidths(topics = 90.dp, messages = 110.dp)).visible.hiddenLabel)
    }

    @Test
    fun `a restored Topic width too wide for the pane never pushes Messages or Last out`() {
        val layout = TreeLayout(topicWidthDp = 900)
        val l = at(400, layout)
        assertEquals(true, l.visible.messages)
        assertEquals(true, l.visible.last)
        assertEquals(TreeColumns.maxTopicWidth(400.dp, CountWidths(), layout), l.topicWidth)
        assertEquals(226.dp, l.topicWidth)
    }

    @Test
    fun `row tooltip keeps path, counts and age`() {
        val branch = RowSummary("a/b", "b", 2, true, false, 12, 340, 0, PreviewText.None)
        assertEquals("a/b · 12 topics · 340 messages · last 3s ago", rowTooltip(branch, 3_000_000_000))
        val leaf = RowSummary("a/b/c", "c", 3, false, false, 0, 1_234, 0, PreviewText.None)
        assertEquals("a/b/c · 1,234 messages · last 3s ago", rowTooltip(leaf, 3_000_000_000))
        assertEquals("a/b/c · 1 topic · 1 message · last 3s ago", rowTooltip(leaf.copy(descendantTopics = 1, messages = 1), 3_000_000_000))
    }
}
