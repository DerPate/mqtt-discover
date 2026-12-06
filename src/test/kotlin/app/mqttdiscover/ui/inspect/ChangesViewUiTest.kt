package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffKind
import app.mqttdiscover.compare.DiffResult
import app.mqttdiscover.compare.DiffRow
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.BaseEntry
import app.mqttdiscover.runtime.HistoryEntry
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.theme.AppTheme
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ChangesViewUiTest {
    private val at = Instant.parse("2026-11-28T10:44:19Z")
    private val before = Instant.parse("2026-11-28T10:43:51Z")
    private val shown =
        MessageRecord(8, Generation(1), "plant/press", at, 0, Payload.utf8("""{"s":"stopped"}"""), 15, Qos.AT_MOST_ONCE, true, null)
    private val older =
        MessageRecord(7, Generation(1), "plant/press", before, 0, Payload.utf8("""{"s":"running"}"""), 15, Qos.AT_MOST_ONCE, true, null)

    private fun snapshot(base: BaseEntry? = null) = SelectionSnapshot(
        "plant/press", 1, shown, false, true, 0,
        listOf(HistoryEntry(8, at, 15, true), HistoryEntry(7, before, 15, true)), before, false, 0, 2,
        base = base,
        compareWith = older,
        compareRevision = 3,
        previousReceiveId = if (base == null) 7 else null,
    )

    private val ready = CompareView.Ready(
        3,
        CompareAgainst.PREVIOUS,
        before,
        at,
        formattedJson = true,
        result = DiffResult.Rows(
            listOf(
                DiffRow(DiffKind.SAME, 1, 1, "{"),
                DiffRow(DiffKind.REMOVED, 2, null, "  \"s\": \"running\""),
                DiffRow(DiffKind.ADDED, null, 2, "  \"s\": \"stopped\""),
                DiffRow(DiffKind.SAME, 3, 3, "}"),
            ),
            changedLines = 1,
            identical = false,
            truncated = false,
            estimatedBytes = 0,
        ),
    )

    private class Recorder : InspectActions {
        val calls = mutableListOf<String>()
        override fun copyTopic() = Unit
        override fun copyToPublisher(r: MessageRecord) = Unit
        override fun prepareRetainedClear(topic: String) = Unit
        override fun pin(id: Long) {
            calls += "pin:$id"
        }
        override fun followLatest() = Unit
        override fun setMode(m: ViewMode) {
            calls += "mode:$m"
        }
        override fun find(q: String) = Unit
        override fun copyAll() = Unit
        override fun setBase(id: Long) {
            calls += "base:$id"
        }
        override fun clearBase() {
            calls += "clearBase"
        }
        override fun copyDiff() {
            calls += "copyDiff"
        }
        override fun export() {
            calls += "export"
        }
    }

    private fun ComposeUiTest.changes(
        compare: CompareView,
        selection: SelectionSnapshot = snapshot(),
        actions: InspectActions = Recorder(),
    ) {
        // The mode is hoisted like App's viewMode: setMode updates it and InspectPane draws it.
        var mode by androidx.compose.runtime.mutableStateOf(ViewMode.FORMATTED)
        val hoisting = object : InspectActions by actions {
            override fun setMode(m: ViewMode) {
                actions.setMode(m)
                mode = m
            }
        }
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(
                        selection,
                        PayloadView.None(
                            1,
                        ),
                        SearchState.Idle, MqttVersion.V5, true, hoisting, ZoneOffset.UTC, compare, mode,
                    )
                }
            }
        }
        onNodeWithText("Changes").performClick()
    }

    private fun SemanticsNodeInteractionsProvider.texts(tag: String): List<String> =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    @Test
    fun `changes view shows removed and added rows and the info line`() = runComposeUiTest {
        val actions = Recorder()
        changes(ready, actions = actions)
        assertEquals("mode:CHANGES", actions.calls.last())
        onNodeWithText("vs previous · 10:43:51.000 → 10:44:19.000 · 1 line changed · JSON formatted").assertExists()
        assertEquals(listOf("{", "  \"s\": \"running\"", "  \"s\": \"stopped\"", "}"), texts("diff-row"))
        assertEquals(listOf("", "−", "+", ""), texts("diff-marker"))
        assertEquals(listOf("1", "2", "2", "3"), texts("diff-gutter"))
        onNodeWithText("Find in payload").assertDoesNotExist()
        onNodeWithText("Copy all").assertDoesNotExist()
        onNodeWithText("Copy diff").performClick()
        assertEquals("copyDiff", actions.calls.last())
    }

    @Test
    fun `gap rows and truncation are labelled`() = runComposeUiTest {
        val rows = DiffResult.Rows(
            listOf(DiffRow(DiffKind.REMOVED, 4, null, "a"), DiffRow(DiffKind.GAP, null, null, "", gapLines = 1_204)),
            changedLines = 1,
            identical = false,
            truncated = true,
            estimatedBytes = 0,
        )
        changes(ready.copy(result = rows))
        assertTrue("… 1,204 unchanged lines …" in texts("diff-row"))
        onNodeWithText("Showing the first 1 change.").assertExists()
    }

    @Test
    fun `no predecessor shows its message`() = runComposeUiTest {
        changes(CompareView.NoPredecessor(3))
        onNodeWithText("No earlier message in history to compare with.").assertExists()
    }

    @Test
    fun `same as base shows its message`() = runComposeUiTest {
        changes(CompareView.SameAsBase(3))
        onNodeWithText("This is the base.").assertExists()
    }

    @Test
    fun `declined shows the reason`() = runComposeUiTest {
        changes(CompareView.Declined(3, "the payload is not UTF-8 text"))
        onNodeWithText("Comparison isn’t available: the payload is not UTF-8 text.").assertExists()
    }

    @Test
    fun `identical messages say so`() = runComposeUiTest {
        val same = DiffResult.Rows(listOf(DiffRow(DiffKind.GAP, null, null, "", gapLines = 3)), 0, true, false, 0)
        changes(ready.copy(result = same))
        onNodeWithText("The two messages are identical.").assertExists()
    }

    @Test
    fun `base slot shows and Clear base calls clearBase`() = runComposeUiTest {
        val actions = Recorder()
        changes(ready.copy(against = CompareAgainst.BASE), snapshot(BaseEntry(7, before, 15, stillInHistory = false)), actions)
        onNodeWithText("Base · pinned").assertExists()
        onNodeWithText("no longer in history").assertExists()
        onNodeWithText("vs base · 10:43:51.000 → 10:44:19.000 · 1 line changed · JSON formatted").assertExists()
        onNodeWithText("Clear base").performClick()
        assertEquals("clearBase", actions.calls.last())
    }

    @Test
    fun `compare with on a history entry calls setBase with its id`() = runComposeUiTest {
        val actions = Recorder()
        changes(ready, actions = actions)
        onNodeWithTag("history:7").performMouseInput { rightClick() }
        onNodeWithText("Compare with…").performClick()
        assertEquals("base:7", actions.calls.last())
    }

    @Test
    fun `changes mode survives leaving Inspect and coming back`() = runComposeUiTest {
        var shown by androidx.compose.runtime.mutableStateOf(true)
        var mode by androidx.compose.runtime.mutableStateOf(ViewMode.FORMATTED)
        val actions = object : InspectActions by Recorder() {
            override fun setMode(m: ViewMode) {
                mode = m
            }
        }
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    if (shown) {
                        InspectPane(
                            snapshot(),
                            PayloadView.None(
                                1,
                            ),
                            SearchState.Idle, MqttVersion.V5, true, actions, ZoneOffset.UTC, ready, mode,
                        )
                    }
                }
            }
        }
        onNodeWithText("Changes").performClick()
        assertEquals(ViewMode.CHANGES, mode)
        shown = false // the Publish tab replaces Inspect
        waitForIdle()
        shown = true
        waitForIdle()
        onNodeWithText("Copy diff").assertExists()
    }

    @Test
    fun `predecessor entry is marked`() = runComposeUiTest {
        changes(ready)
        onNodeWithTag("history:7:previous", useUnmergedTree = true).assertExists()
        onNodeWithTag("history:8:previous", useUnmergedTree = true).assertDoesNotExist()
    }
}
