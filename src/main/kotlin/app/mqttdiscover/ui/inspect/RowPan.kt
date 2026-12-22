package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.foundation.v2.maxScrollOffset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.ui.LocalAppContentWidth
import app.mqttdiscover.ui.theme.Tokens

/** Sideways scroll position of the payload rows (D50), in pixels; the rows read it only while drawing. */
class RowPan : ScrollbarAdapter {
    private var wanted by mutableFloatStateOf(0f)
    private var content by mutableFloatStateOf(0f)
    private var viewport by mutableFloatStateOf(0f)

    /** False when every row fits. */
    val needed: Boolean get() = viewport > 0 && content > viewport

    val offset: Float get() = wanted.coerceIn(0f, maxScrollOffset.toFloat())

    override val scrollOffset: Double get() = offset.toDouble()
    override val contentSize: Double get() = content.toDouble()
    override val viewportSize: Double get() = viewport.toDouble()

    override suspend fun scrollTo(scrollOffset: Double) {
        wanted = scrollOffset.toFloat()
    }

    fun fit(content: Float, viewport: Float) {
        this.content = content
        this.viewport = viewport
    }

    /** Returns how much of [delta] was used. */
    fun moveBy(delta: Float): Float {
        val from = offset
        wanted = from + delta
        return offset - from
    }

    /** Moves as little as needed to show [start] to [end]. */
    fun reveal(start: Float, end: Float) {
        if (end > offset + viewport) wanted = end - viewport
        if (start < offset) wanted = start
    }
}

/** Width of one character of the payload font in pixels; measured over many, because one is rounded. */
@Composable
internal fun rowCharWidth(): Float {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(measurer, density) {
        val style = TextStyle(fontFamily = Tokens.monoFont, fontSize = Tokens.monoSize)
        measurer.measure("0".repeat(MEASURED_CHARS), style, softWrap = false).size.width / MEASURED_CHARS.toFloat()
    }
}

/** Reports how many characters fit in this pane, and the least a row gets in this window (D50). */
@Composable
internal fun Modifier.measureRows(onWrap: (RowWrap) -> Unit): Modifier {
    var width by remember { mutableIntStateOf(0) }
    val charWidth = rowCharWidth()
    val beside = with(LocalDensity.current) { BESIDE_ROWS.toPx() }
    val min = minColumns(LocalAppContentWidth.current)
    val columns = ((width - beside) / charWidth).toInt()
    LaunchedEffect(width > 0, columns, min) { if (width > 0) onWrap(RowWrap(columns, min)) }
    return onSizeChanged { width = it.width }
}

internal fun minColumns(window: Dp): Int = if (window.isSpecified && window > WIDE_WINDOW) MIN_COLUMNS_WIDE else MIN_COLUMNS

private val WIDE_WINDOW = 1_080.dp
private const val MIN_COLUMNS_WIDE = 140
private const val MIN_COLUMNS = 40
private const val MEASURED_CHARS = 100

/** Gap after the line number (16 dp), fold column (18 dp) and vertical scrollbar (12 dp). */
private val BESIDE_ROWS = 46.dp
