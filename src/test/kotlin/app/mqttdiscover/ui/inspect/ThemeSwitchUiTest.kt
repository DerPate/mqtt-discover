package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.compare.DiffKind
import app.mqttdiscover.compare.DiffResult
import app.mqttdiscover.compare.DiffRow
import app.mqttdiscover.core.Payload
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens
import java.time.Instant
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rows already on screen take the new colors when the theme changes (D48). */
@OptIn(ExperimentalTestApi::class)
class ThemeSwitchUiTest {
    @AfterTest
    fun reset() {
        Tokens.theme = Theme.DEFAULT_DARK
    }

    @Test
    fun `a shown payload row is highlighted again`() = runComposeUiTest {
        val src = Payload.utf8("""{"n": 1}""")
        val index = RowIndex.build(src, 100) { true }!!
        setContent {
            AppTheme { Box(Modifier.size(600.dp, 100.dp)) { PayloadRows(src, index, true, GutterMode.LINE_NUMBERS, "k", null, "n") } }
        }
        fun spans() = onNodeWithTag("payload-row").fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles.map { it.item }
        assertTrue(spans().any { it.color == Theme.DEFAULT_DARK.colors.jsonKey })
        Tokens.theme = Theme.LATTE
        waitForIdle()
        assertTrue(spans().any { it.color == Theme.LATTE.colors.jsonKey })
        assertTrue(spans().any { it.background == Theme.LATTE.colors.searchMatch })
        assertTrue(spans().none { it.color == Theme.DEFAULT_DARK.colors.jsonKey })
    }

    @Test
    fun `a shown diff row changes its background and highlighting`() = runComposeUiTest {
        val row = DiffRow(DiffKind.REMOVED, 1, null, "\"s\": 1")
        val at = Instant.EPOCH
        val view = CompareView.Ready(1, CompareAgainst.PREVIOUS, at, at, true, DiffResult.Rows(listOf(row), 1, false, false, 0))
        setContent { AppTheme { Box(Modifier.size(600.dp, 18.dp).background(Tokens.bg)) { DiffViewer(view) } } }
        fun assertDrawnIn(theme: Theme) {
            val node = onNodeWithTag("diff-row")
            val spans = node.fetchSemanticsNode().config[SemanticsProperties.Text].single().spanStyles
            assertEquals(theme.colors.jsonKey, spans.first().item.color)
            val drawn = onRoot().captureToImage().toPixelMap().let { it[it.width / 2, 2] }
            val expected = theme.colors.diffRemovedBg.compositeOver(theme.colors.bg)
            val off = maxOf(abs(drawn.red - expected.red), abs(drawn.green - expected.green), abs(drawn.blue - expected.blue))
            assertTrue(off < 0.02f, "$theme: drawn $drawn, expected $expected")
        }
        assertDrawnIn(Theme.DEFAULT_DARK)
        Tokens.theme = Theme.LATTE
        waitForIdle()
        assertDrawnIn(Theme.LATTE)
    }
}
