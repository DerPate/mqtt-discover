package app.mqttdiscover.ui.status

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.text
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.update.ReleaseNotice
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

data class StatusSegment(val text: String, val warn: Boolean = false)

object StatusSegments {
    /** Fixed ceiling the memory reading is compared against (spec §11: 4 GB budget for the whole process). */
    private const val MEMORY_CEILING = 4_000_000_000L
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun of(
        s: StatusCounters,
        flushIntervalMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        warnings: List<String> = emptyList(),
    ): List<StatusSegment> = buildList {
        warnings.forEach { add(StatusSegment(it, warn = true)) }
        add(StatusSegment("${s.receivedPerSecond.roundToLong().grouped()} msg/s"))
        add(StatusSegment("Processed ${s.processed.grouped()}"))
        add(StatusSegment("Ingress queue ${s.queuedCount.grouped()} · ${PreviewText.sizeLabel(s.queuedBytes)}"))
        val oldest = s.oldestHistoryAt?.let { " · oldest " + time.format(it.atZone(zone)) }.orEmpty()
        add(StatusSegment("History ${s.historyCount.grouped()} msgs · ${PreviewText.sizeLabel(s.historyBytes)}$oldest"))
        add(StatusSegment("Evicted ${s.evicted.grouped()}"))
        if (s.latestPayloadsDropped > 0) add(StatusSegment("Latest payloads dropped ${s.latestPayloadsDropped.grouped()}", warn = true))
        add(StatusSegment("Ingress loss ${s.ingressLoss.grouped()}", warn = s.ingressLoss > 0))
        if (s.payloadsRejected > 0) add(StatusSegment("Payloads not kept ${s.payloadsRejected.grouped()}", warn = true))
        add(
            StatusSegment(
                s.residentBytes?.let {
                    "App memory ${PreviewText.sizeLabel(it)} of ${PreviewText.sizeLabel(MEMORY_CEILING)}"
                } ?: "App memory n/a",
            ),
        )
        add(StatusSegment("Display lag ${s.displayLagMs.grouped()} ms"))
        add(StatusSegment("Update every $flushIntervalMs ms"))
    }
}

/** A bulk retained clear in the status strip (D28). [onRetry] is null when Retry the rest is not possible now. */
class BatchSegment(val batch: ClearBatch, val onStop: () -> Unit, val onRetry: (() -> Unit)?, val onDismiss: () -> Unit)

@Composable
fun StatusStrip(
    status: StatusCounters,
    flushIntervalMs: Long,
    flushed: Boolean,
    warnings: List<String> = emptyList(),
    batch: BatchSegment? = null,
    /** Export progress or result (D33); comes first like the batch line. */
    export: (@Composable () -> Unit)? = null,
    /** A newer release (D42); null shows no update control. */
    updateNotice: ReleaseNotice? = null,
    onOpenUpdate: () -> Unit = {},
) {
    val segments = StatusSegments.of(status, flushIntervalMs, warnings = warnings)
    val dotAlpha by animateFloatAsState(if (flushed) 1f else 0.25f, tween(if (flushed) 0 else flushIntervalMs.toInt()))
    StripRow {
        export?.invoke()
        batch?.let { BatchLine(it) }
        for ((i, seg) in segments.withIndex()) {
            // Notices come first and take the width the counters leave, so a long path never pushes counters off the strip.
            val notice = i < warnings.size
            val text = @Composable {
                Text(
                    seg.text,
                    modifier = if (notice) Modifier.layoutId(StripSlot.Notice) else Modifier,
                    color = if (seg.warn) Tokens.warn else Tokens.muted,
                    fontFamily = Tokens.monoFont,
                    fontSize = Tokens.hintSize,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (i == segments.lastIndex) {
                updateNotice?.let { UpdateButton(it, onOpenUpdate) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).alpha(dotAlpha).background(Tokens.activity, CircleShape))
                    text()
                }
            } else {
                text()
            }
        }
    }
}

/** Who gives way when the strip is too narrow: notices take what the rest leaves, the update hint what notices leave. */
private enum class StripSlot { Fixed, Notice, Update }

/**
 * A row like `Row(spacedBy(18.dp))` that measures by priority (D42): results, counters and the activity indicator first,
 * then notices, then the update hint; children are still placed in declaration order.
 */
@Composable
private fun StripRow(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxSize().padding(horizontal = 12.dp)) { measurables, constraints ->
        val gap = 18.dp.roundToPx()
        val slots = measurables.map { it.layoutId as? StripSlot ?: StripSlot.Fixed }
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        var remaining = constraints.maxWidth - gap * (measurables.size - 1).coerceAtLeast(0)
        for (slot in StripSlot.entries) {
            measurables.forEachIndexed { i, measurable ->
                if (slots[i] == slot) {
                    val placeable = measurable.measure(
                        Constraints(maxWidth = remaining.coerceAtLeast(0), maxHeight = constraints.maxHeight),
                    )
                    placeables[i] = placeable
                    remaining -= placeable.width
                }
            }
        }
        val placed = placeables.filterNotNull()
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else placed.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            var x = 0
            for (placeable in placed) {
                placeable.placeRelative(x, (height - placeable.height) / 2)
                x += placeable.width + gap
            }
        }
    }
}

/** "Update available · vX.Y.Z" or, for a release marked security-related, "Security update · vX.Y.Z" in the warning color. */
@Composable
private fun UpdateButton(notice: ReleaseNotice, onOpen: () -> Unit) {
    Text(
        "${if (notice.security) "Security update" else "Update available"} · v${notice.version}",
        color = if (notice.security) Tokens.warn else Tokens.text,
        fontFamily = Tokens.uiFont,
        fontSize = Tokens.hintSize,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.layoutId(StripSlot.Update)
            .border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .testTag("update:open")
            .padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

// Comes first and keeps its width: the result of a destructive action must not be squeezed by the counters (mockup).
@Composable
private fun BatchLine(b: BatchSegment) {
    val leftovers = (b.batch as? ClearBatch.Finished)?.leftovers.orEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            b.batch.text(),
            color = if (leftovers.isEmpty()) Tokens.text else Tokens.warn,
            fontFamily = Tokens.monoFont,
            fontSize = Tokens.hintSize,
            maxLines = 1,
            softWrap = false,
        )
        when (b.batch) {
            is ClearBatch.Running -> SmallButton("Stop", "batch:stop", true, b.onStop)

            is ClearBatch.Finished -> {
                if (leftovers.isNotEmpty()) SmallButton("Retry the rest", "batch:retry", b.onRetry != null) { b.onRetry?.invoke() }
                SmallButton("×", "batch:dismiss", true, b.onDismiss)
            }
        }
    }
}

/**
 * [text] and a link to [url] that stay until dismissed (D42). The link can be clicked ([onOpen]) or selected and copied,
 * for when the system browser cannot be started.
 */
@Composable
fun LinkNotice(text: String, url: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = Tokens.text, fontFamily = Tokens.uiFont, fontSize = Tokens.hintSize, maxLines = 1, softWrap = false)
                Text(
                    buildAnnotatedString {
                        val style = TextLinkStyles(SpanStyle(color = Tokens.link, textDecoration = TextDecoration.Underline))
                        withLink(LinkAnnotation.Clickable("open", style) { onOpen() }) { append(url) }
                    },
                    fontFamily = Tokens.uiFont,
                    fontSize = Tokens.hintSize,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        SmallButton("×", "linknote:dismiss", true, onDismiss)
    }
}

@Composable
private fun SmallButton(text: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (enabled) Tokens.text else Tokens.faint,
        fontFamily = Tokens.uiFont,
        fontSize = Tokens.hintSize,
        modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 8.dp, vertical = 1.dp),
    )
}
