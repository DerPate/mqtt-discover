package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.FormatResult
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.JsonBlocks
import app.mqttdiscover.payload.JsonStreamFormatter
import app.mqttdiscover.payload.PayloadSearch
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.theme.AppTheme
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class JsonFoldingUiTest {
    private val state = JsonFoldState()
    private var revision by mutableStateOf(1L)
    private var json by mutableStateOf("""{"axes":[{"id":1,"temp":40},{"id":2,"temp":50}],"mode":"auto","tool":{"x":1}}""")
    private var query by mutableStateOf("")

    /** The query of the last search result, when it is behind [query]. */
    private var searched by mutableStateOf<String?>(null)
    private var copied = 0

    private val actions = object : InspectActions {
        override fun copyTopic() = Unit
        override fun copyToPublisher(r: MessageRecord) = Unit
        override fun prepareRetainedClear(topic: String) = Unit
        override fun pin(id: Long) = Unit
        override fun followLatest() = Unit
        override fun setMode(m: ViewMode) = Unit
        override fun find(q: String) = Unit
        override fun export() = Unit
        override fun setBase(id: Long) = Unit
        override fun clearBase() = Unit
        override fun copyDiff() = Unit
        override fun copyAll() {
            copied++
        }
    }

    private fun ComposeUiTest.show(height: Int = 800) {
        setContent {
            val bytes = json.encodeToByteArray()
            val record = MessageRecord(
                revision, Generation(1), "t", Instant.EPOCH, 0, Payload.takeOwnership(bytes), bytes.size, Qos.AT_MOST_ONCE, false, null,
            )
            val recorder = JsonBlocks.Recorder()
            val src = (JsonStreamFormatter.format(ByteArraySource(bytes), 1_000_000, recorder) { true } as FormatResult.Formatted).output
            val index = RowIndex.build(src, 100) { true }!!
            val found = searched ?: query
            val search = if (found.isEmpty()) {
                SearchState.Idle
            } else {
                SearchState.Done(revision, found, PayloadSearch.find(src, index, found) { true }!!)
            }
            AppTheme {
                Box(Modifier.size(1_000.dp, height.dp)) {
                    InspectPane(
                        SelectionSnapshot("t", revision, record, false, true, 0, emptyList(), null, false, 0, 0),
                        PayloadView.Ready(
                            revision, record, src, index, ViewMode.FORMATTED, true, GutterMode.LINE_NUMBERS, null, recorder.build(),
                        ),
                        search, MqttVersion.V5, true, actions, ZoneOffset.UTC,
                        query = query,
                        foldState = state,
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.texts(tag: String): List<String> = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
        .map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text }.trim() }

    private fun ComposeUiTest.fold(n: Int) = onAllNodes(hasTestTag("fold"))[n]

    private val collapsed = listOf("{", "\"axes\": [  … 2 items  ],", "\"mode\": \"auto\",", "\"tool\": {  … 1 key  }", "}")

    @Test
    fun `a triangle folds its block to one line and keeps the line numbers`() = runComposeUiTest {
        show()
        assertEquals(16, texts("payload-row").size)
        onNodeWithContentDescription("Collapse 2 items").performClick()
        assertEquals(listOf("{", "\"axes\": [  … 2 items  ],", "\"mode\": \"auto\","), texts("payload-row").take(3))
        assertEquals(listOf("1", "2", "12"), texts("gutter").take(3))
        onNodeWithContentDescription("Expand 2 items").performClick()
        assertEquals(16, texts("payload-row").size)
    }

    @Test
    fun `clicking the folded line opens it`() = runComposeUiTest {
        show()
        fold(1).performClick()
        onNodeWithText("… 2 items", substring = true).performClick()
        assertEquals(16, texts("payload-row").size)
    }

    @Test
    fun `Shift+click includes everything inside`() = runComposeUiTest {
        show()
        onRoot().performKeyInput { keyDown(Key.ShiftLeft) }
        fold(1).performClick()
        onRoot().performKeyInput { keyUp(Key.ShiftLeft) }
        fold(1).performClick()
        assertEquals(listOf("\"axes\": [", "{  … 2 keys  },", "{  … 2 keys  }", "],"), texts("payload-row").subList(1, 5))
    }

    @Test
    fun `Collapse all keeps the top level, turns into Expand all, and Copy all still works`() = runComposeUiTest {
        show()
        onNodeWithText("Collapse all").performClick()
        assertEquals(collapsed, texts("payload-row"))
        onNodeWithText("Copy all").performClick()
        assertEquals(1, copied)
        onNodeWithText("Expand all").performClick()
        assertEquals(16, texts("payload-row").size)
        onNodeWithText("Collapse all").assertExists()
    }

    @Test
    fun `folds stay for the next message`() = runComposeUiTest {
        show()
        onNodeWithText("Collapse all").performClick()
        json = """{"axes":[{"id":1},{"id":2},{"id":3}],"mode":"manual","tool":{"x":7}}"""
        revision++
        waitForIdle()
        assertEquals(listOf("{", "\"axes\": [  … 3 items  ],", "\"mode\": \"manual\","), texts("payload-row").take(3))
    }

    @Test
    fun `find opens the blocks around its first match once, and only those`() = runComposeUiTest {
        show()
        onNodeWithText("Collapse all").performClick()
        query = "temp"
        waitForIdle()
        assertEquals(
            listOf("{", "\"axes\": [", "{", "\"id\": 1,", "\"temp\": 40", "},", "{  … 2 keys  }", "],"),
            texts("payload-row").take(8),
        )
        // Folded again, it stays folded when the next message arrives with the same query.
        fold(1).performClick()
        json = json.replace("40", "41")
        revision++
        waitForIdle()
        assertEquals(collapsed, texts("payload-row"))
    }

    @Test
    fun `find scrolls to a match that was folded far down`() = runComposeUiTest {
        json = """{"list":[${(1..500).joinToString { "{\"n\":$it}" }}],"end":true}"""
        show(height = 500)
        onNodeWithText("Collapse all").performClick()
        query = "\"n\": 400"
        waitForIdle()
        assertTrue("\"n\": 400" in texts("payload-row"), texts("payload-row").toString())
    }

    @Test
    fun `an older search result does not count as the new query's match`() = runComposeUiTest {
        show()
        onNodeWithText("Collapse all").performClick()
        searched = "auto"
        query = "\"x\""
        waitForIdle()
        searched = null
        waitForIdle()
        assertTrue("\"x\": 1" in texts("payload-row"), texts("payload-row").toString())
    }

    @Test
    fun `searching for the same text again opens its match again`() = runComposeUiTest {
        show()
        query = "temp"
        waitForIdle()
        query = ""
        waitForIdle()
        onNodeWithText("Collapse all").performClick()
        query = "temp"
        waitForIdle()
        assertTrue("\"temp\": 40" in texts("payload-row"), texts("payload-row").toString())
    }

    @Test
    fun `a flat object has no Collapse all`() = runComposeUiTest {
        json = """{"a":1}"""
        show()
        onNodeWithText("Collapse all").assertDoesNotExist()
        assertEquals(1, onAllNodes(hasTestTag("fold")).fetchSemanticsNodes().size)
    }
}
