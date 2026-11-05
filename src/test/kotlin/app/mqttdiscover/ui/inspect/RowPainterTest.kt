package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.theme.Tokens
import org.jetbrains.skia.Image
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RowPainterTest {
    private val base = Color.White
    private val red = Color.Red
    private val bg = Color.Yellow

    @Test
    fun `unstyled text is one run in the base color`() {
        assertEquals(listOf(RowRun(0, 5, base, null)), rowRuns(buildAnnotatedString { append("hello") }, base))
    }

    @Test
    fun `color spans split the row and gaps keep the base color`() {
        val text = buildAnnotatedString {
            append("{\"k\":1}")
            addStyle(SpanStyle(color = red), 1, 4)
        }
        assertEquals(listOf(RowRun(0, 1, base, null), RowRun(1, 4, red, null), RowRun(4, 7, base, null)), rowRuns(text, base))
    }

    @Test
    fun `a match background overlapping a color span is split at every boundary`() {
        val text = buildAnnotatedString {
            append("abcdef")
            addStyle(SpanStyle(color = red), 0, 4)
            addStyle(SpanStyle(background = bg), 2, 5)
        }
        assertEquals(
            listOf(RowRun(0, 2, red, null), RowRun(2, 4, red, bg), RowRun(4, 5, base, bg), RowRun(5, 6, base, null)),
            rowRuns(text, base),
        )
    }

    @Test
    fun `empty text has no runs`() {
        assertEquals(emptyList(), rowRuns(buildAnnotatedString { }, base))
    }

    @Test
    fun `a painted row looks like Compose text with the same styles`() {
        val row = JsonRowHighlighter.highlight(
            "{\"device\":\"press-12\",\"values\":[1.5,2.25],\"ok\":true,\"note\":null}",
            startsInString = false,
        )
        val styled = buildAnnotatedString {
            append(row)
            addStyle(SpanStyle(background = Tokens.warn.copy(alpha = 0.35f)), 2, 8)
        }
        assertLooksLike(
            expected = {
                Text(styled, color = Tokens.text, fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize, maxLines = 1, softWrap = false)
            },
            actual = { PaintedRowText(styled) },
        )
    }

    @Test
    fun `a painted gutter is right-aligned in the faint color like Compose text`() {
        assertLooksLike(
            expected = {
                Text(
                    "12,345,600",
                    color = Tokens.faint,
                    fontFamily = Tokens.monoFont,
                    fontSize = Tokens.monoSize,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(92.dp).padding(end = 12.dp),
                )
            },
            actual = {
                PaintedRowText(
                    AnnotatedString("12,345,600"),
                    Modifier.width(92.dp).padding(end = 12.dp),
                    color = Tokens.faint,
                    alignEnd = true,
                )
            },
        )
    }

    private fun assertLooksLike(expected: @Composable () -> Unit, actual: @Composable () -> Unit) {
        fun render(content: @Composable () -> Unit): Image =
            ImageComposeScene(900, 39, Density(1.5f)) { AppTheme { Box(Modifier.size(600.dp, 26.dp).background(Tokens.bg)) { content() } } }
                .let { scene ->
                    try {
                        scene.render()
                    } finally {
                        scene.close()
                    }
                }
        val a = org.jetbrains.skia.Bitmap.makeFromImage(render(expected))
        val b = org.jetbrains.skia.Bitmap.makeFromImage(render(actual))
        var differing = 0
        var inked = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                val p = a.getColor(x, y)
                val q = b.getColor(x, y)
                if (p != Tokens.bg.toArgb()) inked++
                if ((0..2).any { c -> abs((p shr (8 * c) and 0xFF) - (q shr (8 * c) and 0xFF)) > 24 }) differing++
            }
        }
        assertTrue(inked > 200, "reference rendered nothing")
        assertTrue(differing <= inked / 50, "$differing of $inked inked pixels differ")
    }
}
