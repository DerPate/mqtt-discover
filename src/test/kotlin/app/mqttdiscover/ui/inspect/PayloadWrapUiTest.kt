package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.payload.PayloadSearch
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.ui.LocalAppContentWidth
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PayloadWrapUiTest {
    /** Line n is "n:" and 260 characters, so its rows change with the wrap; the first match of "needle" is in line 150. */
    private val src = ByteArraySource(
        (0 until 300).joinToString("\n") { "$it:" + (if (it == 150) "needle" else "xxxxxx") + "y".repeat(260) }.encodeToByteArray(),
    )
    private var columns by mutableStateOf(100)
    private var query by mutableStateOf("")

    private fun ComposeUiTest.rows(width: Dp = 2_000.dp) = setContent {
        val index = RowIndex.build(src, columns) { true }!!
        val match = PayloadSearch.find(src, index, query) { true }!!.matchRows.firstOrNull()
        AppTheme {
            Box(Modifier.size(width, 400.dp)) {
                PayloadRows(src, index, false, index.gutter, key = Unit, firstMatch = match, query = query)
            }
        }
    }

    private fun ComposeUiTest.texts(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0 }
        .map { n -> n.config[SemanticsProperties.Text].joinToString("") { it.text } }

    private fun ComposeUiTest.wheel(delta: Float, wheel: ScrollWheel = ScrollWheel.Vertical) {
        onRoot().performMouseInput {
            moveTo(center)
            scroll(delta, wheel)
        }
        waitForIdle()
    }

    @Test
    fun `the pane reports how many characters fit and the minimum of its window`() = runComposeUiTest {
        val reports = ArrayList<RowWrap>()
        var pane by mutableStateOf(768.dp)
        var window by mutableStateOf(1_080.dp)
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalAppContentWidth provides window) {
                    Box(Modifier.size(2_000.dp, 100.dp)) { Box(Modifier.size(pane, 100.dp).measureRows(reports::add)) }
                }
            }
        }
        waitForIdle()
        // JetBrains Mono at 12 sp is 7.2 dp wide: (768 - 46) / 7.2.
        assertEquals(listOf(RowWrap(100, 40)), reports)
        window = 1_081.dp
        waitForIdle()
        pane = 905.dp
        waitForIdle()
        assertEquals(listOf(RowWrap(100, 140), RowWrap(119, 140)), reports.drop(1))
    }

    @Test
    fun `the top line stays at the top when the text is wrapped again`() = runComposeUiTest {
        rows()
        wheel(100f)
        val line = texts("gutter").first { it != "↪" }
        assertTrue(line.toInt() > 20, line)
        columns = 270
        waitForIdle()
        assertTrue(line.toInt() - texts("gutter").first().toInt() in 0..1, "$line, then ${texts("gutter").first()}")
        assertFalse("↪" in texts("gutter"))
    }

    @Test
    fun `find scrolls once, not again when the text is wrapped again`() = runComposeUiTest {
        rows()
        query = "needle"
        waitForIdle()
        assertTrue(texts("payload-row").first().startsWith("150:needle"))
        wheel(-50f)
        val line = texts("gutter").first { it != "↪" }.toInt()
        assertTrue(line < 145, "$line")
        columns = 270
        waitForIdle()
        assertTrue(line - texts("gutter").first().toInt() in 0..1)
    }

    @Test
    fun `only rows wider than the pane scroll sideways`() = runComposeUiTest {
        rows(width = 900.dp)
        waitForIdle()
        onNodeWithTag("row-pan").assertDoesNotExist()
        columns = 140
        waitForIdle()
        onNodeWithTag("row-pan").assertExists()
    }

    @Test
    fun `sideways scrolling stays within the row and shows a match with the least movement`() {
        val pan = RowPan()
        pan.fit(content = 1_000f, viewport = 400f)
        assertTrue(pan.needed)
        assertEquals(600f, pan.moveBy(900f))
        pan.reveal(700f, 760f)
        assertEquals(600f, pan.offset)
        pan.reveal(100f, 160f)
        assertEquals(100f, pan.offset)
        pan.reveal(560f, 620f)
        assertEquals(220f, pan.offset)
        pan.fit(content = 1_000f, viewport = 1_200f)
        assertFalse(pan.needed)
        assertEquals(0f, pan.offset)
    }
}
