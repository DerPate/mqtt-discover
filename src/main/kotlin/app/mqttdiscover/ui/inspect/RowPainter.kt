package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import app.mqttdiscover.ui.theme.Tokens
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Paint
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider

internal data class RowRun(val start: Int, val end: Int, val color: Color, val background: Color?)

/** Flattens color and background spans (highlighting, search matches) into non-overlapping runs; later spans win. */
internal fun rowRuns(text: AnnotatedString, base: Color): List<RowRun> {
    if (text.isEmpty()) return emptyList()
    val spans = text.spanStyles
    val cuts = sortedSetOf(0, text.length)
    for (s in spans) {
        cuts += s.start.coerceIn(0, text.length)
        cuts += s.end.coerceIn(0, text.length)
    }
    return cuts.zipWithNext().filter { (a, b) -> b > a }.map { (a, b) ->
        val covering = spans.filter { it.start <= a && it.end >= b }
        RowRun(
            a,
            b,
            covering.lastOrNull { it.item.color.isSpecified }?.item?.color ?: base,
            covering.lastOrNull { it.item.background.isSpecified }?.item?.background,
        )
    }
}

/**
 * Paints one payload row as a Skia paragraph that is closed right after drawing. Compose `Text` leaves each row's
 * paragraph and per-span styles to the garbage collector; fast scrolling through a 25 MB payload then piled up
 * gigabytes of native memory before the tiny Java wrappers were collected (docs/evidence/memory.md).
 */
@Composable
fun PaintedRowText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Tokens.text,
    alignEnd: Boolean = false,
    /** Pixels scrolled sideways, read while drawing. */
    pan: () -> Float = { 0f },
) {
    androidx.compose.foundation.layout.Box(
        modifier.fillMaxSize().clipToBounds().semantics { this.text = text }.drawBehind {
            val fontSize = Tokens.monoSize.toPx()
            drawIntoCanvas { canvas ->
                val builder = ParagraphBuilder(PARAGRAPH_STYLE, RowFonts.collection)
                val paragraph = try {
                    for (run in rowRuns(text, color)) {
                        builder.pushStyle(RowFonts.style(run.color, run.background, fontSize))
                        builder.addText(text.text.substring(run.start, run.end))
                        builder.popStyle()
                    }
                    builder.build()
                } finally {
                    builder.close()
                }
                try {
                    paragraph.layout(Float.POSITIVE_INFINITY)
                    paragraph.paint(canvas.skiaCanvas, if (alignEnd) size.width - paragraph.maxIntrinsicWidth else -pan(), 0f)
                } finally {
                    paragraph.close()
                }
            }
        },
    )
}

private val PARAGRAPH_STYLE = ParagraphStyle()

/** Fonts and the few text styles rows use (one per color, background and size), shared for the life of the process. */
private object RowFonts {
    private const val FAMILY = "JetBrains Mono"

    val collection: FontCollection by lazy {
        val bytes = RowFonts::class.java.getResourceAsStream("/${Tokens.MONO_REGULAR_FILE}")!!.use { it.readBytes() }
        val typeface = FontMgr.default.makeFromData(Data.makeFromBytes(bytes))!!
        // The system font manager stays as fallback for glyphs JetBrains Mono lacks, as with Compose text.
        FontCollection().setAssetFontManager(
            TypefaceFontProvider().registerTypeface(typeface, FAMILY),
        ).setDefaultFontManager(FontMgr.default)
    }

    private val styles = HashMap<Triple<Int, Int?, Float>, TextStyle>()

    fun style(color: Color, background: Color?, size: Float): TextStyle =
        styles.getOrPut(Triple(color.toArgb(), background?.toArgb(), size)) {
            TextStyle().setFontFamilies(arrayOf(FAMILY)).setFontSize(size).setColor(color.toArgb()).apply {
                if (background != null) setBackground(Paint().apply { this.color = background.toArgb() })
            }
        }
}
