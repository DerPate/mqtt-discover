package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.EncodedPayloadRows
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.SearchResult
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.HistoryEntry
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.theme.AppTheme
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class InspectPaneUiTest {
    private val at = Instant.parse("2026-11-03T08:15:42.123Z")
    private val props = PublishProperties(
        contentType = "application/json",
        payloadFormat = PayloadFormat.UTF_8,
        messageExpirySeconds = 60,
        userProperties = listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3")),
    )
    private val record =
        MessageRecord(7, Generation(1), "plant/line-1/temp", at, 0, Payload.utf8("""{"t":70.2}"""), 10, Qos.AT_LEAST_ONCE, true, props)

    private fun snapshot(
        shown: MessageRecord? = record,
        pinned: Boolean = false,
        still: Boolean = true,
        newer: Int = 0,
        structural: Boolean = false,
        path: String = "plant/line-1/temp",
    ) = SelectionSnapshot(
        path, 1, shown, pinned, still, newer,
        listOf(HistoryEntry(8, at.plusMillis(500), 412, false), HistoryEntry(7, at, 10, true)), at, structural, 2, 7,
    )

    private class Recorder : InspectActions {
        var query by androidx.compose.runtime.mutableStateOf("")
        val calls = mutableListOf<String>()
        override fun copyTopic() {
            calls += "copyTopic"
        }
        override fun copyToPublisher(r: MessageRecord) {
            calls += "copyToPublisher:${r.receiveId}"
        }
        override fun prepareRetainedClear(topic: String) {
            calls += "clear:$topic"
        }
        override fun pin(id: Long) {
            calls += "pin:$id"
        }
        override fun followLatest() {
            calls += "follow"
        }
        override fun setMode(m: ViewMode) {
            calls += "mode:$m"
        }
        override fun find(q: String) {
            query = q
            calls += "find:$q"
        }
        override fun copyAll() {
            calls += "copyAll"
        }
        override fun saveOriginal(r: MessageRecord) {
            calls += "save:${r.receiveId}"
        }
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

    private fun ready(text: String, gutter: GutterMode = GutterMode.LINE_NUMBERS): PayloadView.Ready {
        val src = ByteArraySource(text.encodeToByteArray())
        return PayloadView.Ready(1, record, src, RowIndex.build(src, 100) { true }!!, ViewMode.RAW, true, gutter, null)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.pane(
        selection: SelectionSnapshot?,
        view: PayloadView = PayloadView.None(1),
        search: SearchState = SearchState.Idle,
        version: MqttVersion = MqttVersion.V5,
        connected: Boolean = true,
        actions: Recorder = Recorder(),
    ) = setContent {
        AppTheme {
            Box(Modifier.size(1_000.dp, 800.dp)) {
                InspectPane(selection, view, search, version, connected, actions, ZoneOffset.UTC, query = actions.query)
            }
        }
    }

    private fun SemanticsNodeInteractionsProvider.texts(tag: String): List<String> =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    @Test
    fun `binary payload shows Hex rows with byte offsets and disables text views`() = runComposeUiTest {
        val actions = Recorder()
        val bin = record.copy(payload = Payload.takeOwnership(ByteArray(20) { it.toByte() }), payloadSize = 20)
        val rows = EncodedPayloadRows(bin.payload!!, PayloadEncoding.HEX)
        pane(snapshot(shown = bin), PayloadView.Bytes(1, bin, rows, binary = true), actions = actions)
        assertEquals(listOf("00 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d 0e 0f", "10 11 12 13"), texts("payload-row"))
        assertEquals(listOf("0", "16"), texts("gutter"))
        onNodeWithText("Raw").assertIsNotEnabled()
        onNodeWithText("Formatted").assertIsNotEnabled()
        onNodeWithText("Find in payload").assertDoesNotExist()
        onNodeWithText("Copy all").assertIsNotEnabled()
        onNodeWithText("20 B · 2 rows").assertExists()
        onNodeWithText("Base64").performClick()
        onNodeWithText("Raw").performClick()
        assertEquals(listOf("mode:BASE64"), actions.calls)
    }

    @Test
    fun `Save original payload saves the shown record and needs its bytes`() = runComposeUiTest {
        val actions = Recorder()
        var shown by androidx.compose.runtime.mutableStateOf(record)
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snapshot(shown = shown), ready("{}"), SearchState.Idle, MqttVersion.V5, true, actions, ZoneOffset.UTC)
                }
            }
        }
        onNodeWithText("Save original payload…").performClick()
        assertEquals(listOf("save:7"), actions.calls)
        shown = record.copy(payload = null)
        waitForIdle()
        onNodeWithText("Save original payload…").assertIsNotEnabled()
    }

    @Test
    fun `Changes explains that binary payloads need a byte view`() = runComposeUiTest {
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(
                        snapshot(), PayloadView.None(1), SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC,
                        compare = CompareView.NeedsText(1), mode = ViewMode.CHANGES,
                    )
                }
            }
        }
        onNodeWithText("Changes requires UTF-8 text. View the original bytes in Hex or Base64.").assertExists()
    }

    @Test
    fun `structural selection shows grouping text`() = runComposeUiTest {
        pane(snapshot(shown = null, structural = true, path = "plant"))
        onNodeWithText("plant has no message of its own. It groups 2 topics with 7 messages. Expand it and pick a topic.").assertExists()
    }

    @Test
    fun `empty states`() = runComposeUiTest {
        var connected by androidx.compose.runtime.mutableStateOf(true)
        setContent {
            AppTheme { InspectPane(null, PayloadView.None(0), SearchState.Idle, MqttVersion.V5, connected, Recorder(), ZoneOffset.UTC) }
        }
        onNodeWithText("Select a topic in the tree to inspect its latest message.").assertExists()
        connected = false
        waitForIdle()
        onNodeWithText("Connect to an environment to start receiving messages.").assertExists()
    }

    @Test
    fun `pin banner copy`() = runComposeUiTest {
        val actions = Recorder()
        var snap by androidx.compose.runtime.mutableStateOf(snapshot(pinned = true, newer = 3))
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snap, PayloadView.None(1), SearchState.Idle, MqttVersion.V5, true, actions, ZoneOffset.UTC)
                }
            }
        }
        onNodeWithText("Pinned message from 08:15:42.123 · 3 newer messages since").assertExists()
        onNodeWithText("Back to latest").performClick()
        assertEquals(listOf("follow"), actions.calls)
        snap = snapshot(pinned = true, newer = 1)
        waitForIdle()
        onNodeWithText("Pinned message from 08:15:42.123 · 1 newer message since").assertExists()
        snap = snapshot(pinned = true, still = false, newer = 5)
        waitForIdle()
        onNodeWithText("Pinned message from 08:15:42.123 · no longer in history, kept while pinned").assertExists()
    }

    @Test
    fun `metadata grid and header actions`() = runComposeUiTest {
        val actions = Recorder()
        pane(snapshot(), actions = actions)
        onAllNodesWithText("08:15:42.123").assertCountEquals(2) // grid and history entry
        listOf("10 bytes", "1", "set (retained delivery)", "application/json", "UTF-8 (1)", "60 s (as received)").forEach {
            onNodeWithText(it, useUnmergedTree = true).assertExists()
        }
        onNodeWithText("Copy topic").performClick()
        onNodeWithText("Copy to publisher").performClick()
        onNodeWithText("Clear retained message…").performClick()
        assertEquals(listOf("copyTopic", "copyToPublisher:7", "clear:plant/line-1/temp"), actions.calls)
    }

    @Test
    fun `mqtt 3 shows properties unavailable`() = runComposeUiTest {
        pane(snapshot(shown = record.copy(properties = null)), version = MqttVersion.V3_1_1)
        onNodeWithText("Not available on an MQTT 3.1.1 connection").assertExists()
    }

    @Test
    fun `dropped properties show the memory notice and block copy to publisher`() = runComposeUiTest {
        val actions = Recorder()
        pane(snapshot(shown = record.copy(properties = null, propertiesDropped = true)), actions = actions)
        onNodeWithText("MQTT 5 properties were not retained because of the memory limit.", useUnmergedTree = true).assertExists()
        onNodeWithText("Copy to publisher").assertIsNotEnabled()
        onNodeWithText("Copy to publisher").performClick()
        assertEquals(emptyList(), actions.calls)
    }

    @Test
    fun `user properties keep order and duplicates`() = runComposeUiTest {
        pane(snapshot())
        onNodeWithText("User properties (3, in received order)").assertExists()
        assertEquals(listOf("a = 1", "a = 2", "b = 3"), texts("userprop"))
    }

    @Test
    fun `history column lists entries and pins on click`() = runComposeUiTest {
        val actions = Recorder()
        pane(snapshot(), actions = actions)
        onNodeWithText("History · 2 kept · oldest 08:15:42.123").assertExists()
        onNodeWithText("412 B").assertExists()
        onNodeWithText("10 B · R").assertExists()
        onNodeWithText("08:15:42.623").performClick()
        assertEquals(listOf("pin:8"), actions.calls)
    }

    @Test
    fun `Back to latest in the banner is the only way back to live messages`() = runComposeUiTest {
        var snap by androidx.compose.runtime.mutableStateOf(snapshot())
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snap, PayloadView.None(1), SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC)
                }
            }
        }
        onNodeWithText("Back to latest").assertDoesNotExist()
        onNodeWithText("Follow latest").assertDoesNotExist()
        snap = snapshot(pinned = true, newer = 3)
        waitForIdle()
        onNodeWithText("Back to latest").assertExists()
        onNodeWithText("Follow latest").assertDoesNotExist()
    }

    @Test
    fun `viewer rows, gutter and search info`() = runComposeUiTest {
        val view = ready("{\n  \"t\": 70.2\n}")
        pane(snapshot(), view = view, search = SearchState.Done(view.index, "t", SearchResult(intArrayOf(1, 1), 2, false)))
        assertEquals(listOf("1", "2", "3"), texts("gutter"))
        assertEquals(listOf("{", "  \"t\": 70.2", "}"), texts("payload-row"))
        onNodeWithTag("find").performTextInput("t")
        onNodeWithText("2 matches").assertExists()
        onNodeWithText("10 B · 3 lines").assertExists()
        onNodeWithText("Copy all").assertExists()
    }

    @Test
    fun `byte offset gutter and empty payload`() = runComposeUiTest {
        var view by androidx.compose.runtime.mutableStateOf<PayloadView>(ready("x".repeat(1_250), GutterMode.BYTE_OFFSETS))
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snapshot(), view, SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC)
                }
            }
        }
        assertEquals(listOf("0", "100", "200"), texts("gutter").take(3))
        assertEquals("1,200", texts("gutter").last { it == "1,200" })
        view = PayloadView.Empty(1)
        waitForIdle()
        onNodeWithText("Empty payload (0 bytes).").assertExists()
    }

    @Test
    fun `copy to publisher is disabled when the payload was not kept`() = runComposeUiTest {
        val actions = Recorder()
        pane(snapshot(shown = record.copy(payload = null, payloadSize = 30_000_000)), view = PayloadView.NotRetained(1), actions = actions)
        onNodeWithText("Copy to publisher").performClick()
        onNodeWithText("Payload not kept (over the size or memory limit).").assertExists()
        assertEquals(emptyList(), actions.calls)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.sized(
        width: Int,
        actions: Recorder = Recorder(),
        historyFolded: Boolean? = null,
        onHistoryFold: (Boolean) -> Unit = {},
    ) = setContent {
        AppTheme {
            Box(Modifier.size(width.dp, 700.dp)) {
                InspectPane(
                    snapshot(), ready("{}"), SearchState.Idle, MqttVersion.V5, true, actions, ZoneOffset.UTC,
                    historyFolded = historyFolded, onHistoryFold = onHistoryFold,
                )
            }
        }
    }

    @Test
    fun `a narrow Inspect moves secondary actions into More`() = runComposeUiTest {
        val actions = Recorder()
        sized(700, actions)
        onNodeWithText("Clear retained message…").assertDoesNotExist()
        onNodeWithText("Export…").assertDoesNotExist()
        onNodeWithText("Save original payload…").assertDoesNotExist()
        onNodeWithText("More ▾").performClick()
        onNodeWithText("Clear retained message…").performClick()
        onNodeWithText("More ▾").performClick()
        onNodeWithText("Export…").performClick()
        onNodeWithText("More ▾").performClick()
        onNodeWithText("Save original payload…").performClick()
        assertEquals(listOf("clear:plant/line-1/temp", "export", "save:7"), actions.calls)
    }

    @Test
    fun `a narrow Inspect shows history entries on two lines in a 124 dp column`() = runComposeUiTest {
        sized(700)
        onNodeWithTag("history-column").assertWidthIsEqualTo(124.dp)
        val inEntry = androidx.compose.ui.test.hasAnyAncestor(hasTestTag("history:7"))
        val time = onNode(androidx.compose.ui.test.hasText("08:15:42.123") and inEntry, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val size = onNode(androidx.compose.ui.test.hasText("10 B · R") and inEntry, useUnmergedTree = true).getUnclippedBoundsInRoot()
        kotlin.test.assertTrue(size.top >= time.bottom, "size below time: $time / $size")
    }

    @Test
    fun `a wide Inspect keeps its actions inline`() = runComposeUiTest {
        sized(900)
        onNodeWithText("Clear retained message…").assertExists()
        onNodeWithText("Export…").assertExists()
        onNodeWithText("Save original payload…").assertExists()
        onNodeWithText("More ▾").assertDoesNotExist()
        onNodeWithTag("history-column").assertWidthIsEqualTo(190.dp)
    }

    @Test
    fun `history starts folded below 560 dp and its rail unfolds it`() = runComposeUiTest {
        val choices = mutableListOf<Boolean>()
        sized(500, onHistoryFold = { choices += it })
        onNodeWithTag("history-column").assertDoesNotExist()
        onNodeWithText("History · 2").assertExists()
        onNodeWithTag("history:rail").performClick()
        assertEquals(listOf(false), choices)
    }

    @Test
    fun `the user's unfold wins in a narrow Inspect and the fold button folds again`() = runComposeUiTest {
        val choices = mutableListOf<Boolean>()
        sized(500, historyFolded = false, onHistoryFold = { choices += it })
        onNodeWithTag("history-column").assertExists()
        onNodeWithTag("history:fold").performClick()
        assertEquals(listOf(true), choices)
    }

    @Test
    fun `a short window starts the metadata as one line with Details`() = runComposeUiTest {
        val opens = mutableListOf<Boolean>()
        setContent {
            AppTheme {
                androidx.compose.runtime.CompositionLocalProvider(app.mqttdiscover.ui.LocalAppContentHeight provides 700.dp) {
                    Box(Modifier.size(1_000.dp, 700.dp)) {
                        InspectPane(
                            snapshot(),
                            ready("{}"),
                            SearchState.Idle,
                            MqttVersion.V5,
                            true,
                            Recorder(),
                            ZoneOffset.UTC,
                            onMetadataOpen = { opens += it },
                        )
                    }
                }
            }
        }
        onNodeWithTag("metadata-summary").assertExists()
        onNodeWithText("Content type").assertDoesNotExist()
        listOf("08:15:42.123", "10 bytes", "QoS 1", "Retained", "3 properties · 3 user properties").forEach {
            onNode(
                androidx.compose.ui.test.hasText(it) and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("metadata-summary")),
                useUnmergedTree = true,
            )
                .assertExists()
        }
        onNodeWithText("Details ▾").performClick()
        assertEquals(listOf(true), opens)
    }

    @Test
    fun `the open metadata grid offers Less`() = runComposeUiTest {
        val opens = mutableListOf<Boolean>()
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 700.dp)) {
                    InspectPane(
                        snapshot(), ready("{}"), SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC,
                        metadataOpen = true, onMetadataOpen = { opens += it },
                    )
                }
            }
        }
        onNodeWithText("Content type").assertExists()
        onNodeWithText("Less ▴").performClick()
        assertEquals(listOf(false), opens)
    }

    @Test
    fun `the gutter fits its digits`() = runComposeUiTest {
        pane(snapshot(), ready("a\nb\nc"))
        val width = onAllNodes(hasTestTag("gutter")).onFirst().getUnclippedBoundsInRoot().let { it.right - it.left }
        // 80 dp is the text area of the former fixed 92-dp gutter.
        kotlin.test.assertTrue(width < 80.dp, "gutter $width")
    }

    @Test
    fun `a long byte-offset gutter is wide enough for its last offset`() = runComposeUiTest {
        val text = "x".repeat(2_000_000)
        val view = ready(text, GutterMode.BYTE_OFFSETS)
        val label = view.index.rowStarts[view.index.rowCount - 1].let { "%,d".format(java.util.Locale.US, it) }
        kotlin.test.assertTrue(label.length >= 9, label)
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snapshot(), view, SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC)
                }
                androidx.compose.material3.Text(
                    label,
                    style = androidx.compose.ui.text.TextStyle(
                        fontFamily = app.mqttdiscover.ui.theme.Tokens.monoFont,
                        fontSize = app.mqttdiscover.ui.theme.Tokens.monoSize,
                    ),
                    softWrap = false,
                    modifier = Modifier.wrapContentSize(unbounded = true).testTag("probe"),
                )
            }
        }
        val probe = onNodeWithTag("probe").getUnclippedBoundsInRoot().let { it.right - it.left }
        val gutter = onAllNodes(hasTestTag("gutter")).onFirst().getUnclippedBoundsInRoot().let { it.right - it.left }
        // The tagged node is the gutter's text area, inside its 12-dp gap to the row.
        kotlin.test.assertTrue(gutter >= probe, "gutter $gutter, label $probe")
    }

    @Test
    fun `a narrow viewer toolbar wraps instead of cutting the size info`() = runComposeUiTest {
        sized(600, historyFolded = false)
        val copy = onNodeWithText("Copy all").getUnclippedBoundsInRoot()
        kotlin.test.assertTrue(copy.right <= 600.dp, "Copy all ends at ${copy.right}")
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        onNodeWithText("10 B · 1 line").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val r = results.single()
        val needed = r.multiParagraph.intrinsics.maxIntrinsicWidth
        kotlin.test.assertTrue(r.size.width >= kotlin.math.floor(needed), "size info is ${r.size.width} px wide, needs $needed")
    }

    @Test
    fun `a wrapped last line does not shrink the line-number gutter`() = runComposeUiTest {
        val text = (1..1_200).joinToString("\n") { "l$it" } + "\n" + "y".repeat(250)
        val view = ready(text)
        setContent {
            AppTheme {
                Box(Modifier.size(1_000.dp, 800.dp)) {
                    InspectPane(snapshot(), view, SearchState.Idle, MqttVersion.V5, true, Recorder(), ZoneOffset.UTC)
                }
                androidx.compose.material3.Text(
                    "1,201",
                    style = androidx.compose.ui.text.TextStyle(
                        fontFamily = app.mqttdiscover.ui.theme.Tokens.monoFont,
                        fontSize = app.mqttdiscover.ui.theme.Tokens.monoSize,
                    ),
                    softWrap = false,
                    modifier = Modifier.wrapContentSize(unbounded = true).testTag("probe"),
                )
            }
        }
        val probe = onNodeWithTag("probe").getUnclippedBoundsInRoot().let { it.right - it.left }
        val gutter = onAllNodes(hasTestTag("gutter")).onFirst().getUnclippedBoundsInRoot().let { it.right - it.left }
        kotlin.test.assertTrue(gutter >= probe, "gutter $gutter, label $probe")
    }

    @Test
    fun `in the narrow history column the Clear base button is not squeezed`() = runComposeUiTest {
        val withBase = snapshot().copy(base = app.mqttdiscover.runtime.BaseEntry(3, at, 99, stillInHistory = false))
        setContent {
            AppTheme {
                Box(Modifier.size(700.dp, 700.dp)) {
                    InspectPane(
                        withBase,
                        ready("{}"),
                        SearchState.Idle,
                        MqttVersion.V5,
                        true,
                        Recorder(),
                        ZoneOffset.UTC,
                        historyFolded = false,
                    )
                }
            }
        }
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        onNode(androidx.compose.ui.test.hasText("Clear base"), useUnmergedTree = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val r = results.single()
        kotlin.test.assertEquals(1, r.lineCount, "Clear base wraps")
        kotlin.test.assertTrue(r.size.width >= kotlin.math.floor(r.multiParagraph.intrinsics.maxIntrinsicWidth), "Clear base is cut")
    }
}
