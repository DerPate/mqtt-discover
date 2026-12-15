package app.mqttdiscover.ui.tree

import androidx.compose.ui.unit.dp
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.RowSummary
import kotlin.test.Test
import kotlin.test.assertEquals

class TreeColumnsTest {
    @Test
    fun `columns drop at 560, 420 and 350 dp and the hidden ones are named`() {
        assertEquals(VisibleColumns(preview = true, topics = true, messages = true), TreeColumns.visibleFor(560.dp))
        assertEquals(null, TreeColumns.visibleFor(560.dp).hiddenLabel)
        assertEquals(VisibleColumns(preview = false, topics = true, messages = true), TreeColumns.visibleFor(559.dp))
        assertEquals("Hidden: Payload", TreeColumns.visibleFor(559.dp).hiddenLabel)
        assertEquals("Hidden: Payload", TreeColumns.visibleFor(420.dp).hiddenLabel)
        assertEquals("Hidden: Payload · Topics", TreeColumns.visibleFor(419.dp).hiddenLabel)
        assertEquals("Hidden: Payload · Topics", TreeColumns.visibleFor(350.dp).hiddenLabel)
        assertEquals("Hidden: Payload · Topics · Messages", TreeColumns.visibleFor(349.dp).hiddenLabel)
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
