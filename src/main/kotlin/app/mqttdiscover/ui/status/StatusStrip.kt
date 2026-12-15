package app.mqttdiscover.ui.status

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.mqttdiscover.core.grouped
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.text
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.update.ReleaseNotice
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/**
 * One status counter or notice. [rank] orders which counters give way when the strip is too narrow, highest first (D44);
 * null never goes: the rate, ingress loss, notices and every segment in its warning state.
 */
data class StatusSegment(val text: String, val warn: Boolean = false, val rank: Int? = null)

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
        add(StatusSegment("Processed ${s.processed.grouped()}", rank = 5))
        add(StatusSegment("Ingress queue ${s.queuedCount.grouped()} · ${PreviewText.sizeLabel(s.queuedBytes)}", rank = 6))
        val oldest = s.oldestHistoryAt?.let { " · oldest " + time.format(it.atZone(zone)) }.orEmpty()
        add(StatusSegment("History ${s.historyCount.grouped()} msgs · ${PreviewText.sizeLabel(s.historyBytes)}$oldest", rank = 4))
        add(if (s.evicted > 0) StatusSegment("Evicted ${s.evicted.grouped()}", warn = true) else StatusSegment("Evicted 0", rank = 7))
        if (s.latestPayloadsDropped > 0) add(StatusSegment("Latest payloads dropped ${s.latestPayloadsDropped.grouped()}", warn = true))
        add(StatusSegment("Ingress loss ${s.ingressLoss.grouped()}", warn = s.ingressLoss > 0))
        if (s.payloadsRejected > 0) add(StatusSegment("Payloads not kept ${s.payloadsRejected.grouped()}", warn = true))
        add(
            StatusSegment(
                s.residentBytes?.let {
                    "App memory ${PreviewText.sizeLabel(it)} of ${PreviewText.sizeLabel(MEMORY_CEILING)}"
                } ?: "App memory n/a",
                rank = 2,
            ),
        )
        add(StatusSegment("Display lag ${s.displayLagMs.grouped()} ms", rank = 3))
        add(StatusSegment("Update every $flushIntervalMs ms", rank = 8))
    }
}

object StatusFit {
    /**
     * Indexes of the counters to hide (D44): highest [ranks] first, never an unranked one, until the shown counters, the
     * [fixedWidth] parts and the "+N more" button ([moreWidth] of N) fit [available]. Each shown counter costs a [gap].
     */
    fun hidden(
        widths: List<Int>,
        ranks: List<Int?>,
        fixedWidth: Int,
        available: Int,
        gap: Int,
        /** Entries already in the "+N more" list besides hidden counters (a moved export or batch result). */
        extra: Int = 0,
        moreWidth: (Int) -> Int,
    ): Set<Int> {
        val hidden = mutableSetOf<Int>()
        fun total() = fixedWidth + widths.indices.filter { it !in hidden }.sumOf { widths[it] + gap } +
            if (hidden.isEmpty() && extra == 0) 0 else gap + moreWidth(hidden.size + extra)
        val candidates = widths.indices.filter { ranks[it] != null }.sortedByDescending { ranks[it] }
        for (i in candidates) {
            if (total() <= available) break
            hidden += i
        }
        return hidden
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
    /** Export progress or result (D33), null while there is none; comes first like the batch line. */
    export: (@Composable () -> Unit)? = null,
    /** A newer release (D42); null shows no update control. */
    updateNotice: ReleaseNotice? = null,
    onOpenUpdate: () -> Unit = {},
) {
    val segments = StatusSegments.of(status, flushIntervalMs, warnings = warnings)
    val dotAlpha by animateFloatAsState(if (flushed) 1f else 0.25f, tween(if (flushed) 0 else flushIntervalMs.toInt()))
    StripLayout(
        segments = segments,
        notices = warnings.size,
        lead = if (export == null && batch == null) {
            null
        } else {
            {
                export?.invoke()
                batch?.let { BatchLine(it) }
            }
        },
        update = { updateNotice?.let { UpdateButton(it, onOpenUpdate) } },
        dot = { Box(Modifier.size(8.dp).alpha(dotAlpha).background(Tokens.activity, CircleShape)) },
    )
}

@Composable
private fun SegmentText(seg: StatusSegment) {
    Text(
        seg.text,
        color = if (seg.warn) Tokens.warn else Tokens.muted,
        fontFamily = Tokens.monoFont,
        fontSize = Tokens.hintSize,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * The strip by priority (D42, D44): export and batch results, the update hint, the activity dot and unranked counters keep
 * their width; ranked counters give way behind "+N more" at the right end; notices (the first [notices] segments) take
 * what is left and may end in an ellipsis. Everything is placed in declaration order, the update hint before the last
 * counter's place and the dot directly before "Update every".
 */
@Composable
private fun StripLayout(
    segments: List<StatusSegment>,
    notices: Int,
    lead: (@Composable () -> Unit)?,
    update: @Composable () -> Unit,
    dot: @Composable () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    SubcomposeLayout(Modifier.fillMaxSize().padding(horizontal = 12.dp)) { constraints ->
        val gap = STRIP_GAP.roundToPx()
        val dotGap = 6.dp.roundToPx()
        val loose = Constraints(maxHeight = constraints.maxHeight)
        // Measured in a probe without semantics, so a result that moves into the list is not also in the strip's tree.
        val leadWidth = lead?.let { content ->
            subcompose("leadProbe") {
                Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(STRIP_GAP)) { content() }
            }.single().measure(loose).width + gap
        } ?: 0
        val updates = subcompose("update", update).map { it.measure(loose) }
        val dotPlaceable = subcompose("dot", dot).single().measure(loose)
        val counters = (notices until segments.size).toList()

        // Widths come from the text measurer: a composed but unplaced counter would still be in the semantics tree.
        fun textWidth(text: String) = measurer.measure(text, SEGMENT_STYLE, softWrap = false, maxLines = 1).size.width
        // A notice keeps a readable width: counters give way behind "+N more" before it shrinks below that (D44).
        val noticeFloor = (0 until notices).sumOf { minOf(textWidth(segments[it].text), NOTICE_MIN.roundToPx()) }
        val base = updates.sumOf { it.width + gap } + dotPlaceable.width + gap * notices + noticeFloor
        val widths = counters.map { textWidth(segments[it].text) }
        val unranked = counters.indices.filter { segments[counters[it]].rank == null }.sumOf { widths[it] + gap }
        // Last resort when even the parts that never give way don't fit (D44): the export or batch result moves into +N more.
        val inList = lead != null && base + leadWidth + unranked > constraints.maxWidth
        val leads = if (lead != null && !inList) subcompose("lead", lead).map { it.measure(loose) } else emptyList()
        val fixed = base + leads.sumOf { it.width + gap }
        val extra = if (inList) 1 else 0
        val hidden = StatusFit.hidden(widths, counters.map { segments[it].rank }, fixed, constraints.maxWidth, gap, extra) { n ->
            textWidth("+$n more") + MORE_PADDING.roundToPx() * 2
        }.map { counters[it] }.toSet()
        val counterPlaceables = counters.filter { it !in hidden }
            .associateWith { i -> subcompose("seg$i") { SegmentText(segments[i]) }.single().measure(loose) }
        val more = if (hidden.isEmpty() && !inList) {
            null
        } else {
            subcompose("more") { MoreButton(hidden.size + extra, segments, lead.takeIf { inList }) }.single().measure(loose)
        }
        val used = fixed - noticeFloor + counterPlaceables.values.sumOf { it.width + gap } + (more?.let { it.width + gap } ?: 0)
        var left = (constraints.maxWidth - used).coerceAtLeast(0)
        val noticePlaceables = (0 until notices).associateWith { i ->
            // Free text may end in "…"; the full notice stays on hover and in the +N more list.
            subcompose("seg$i") {
                Tooltip(segments[i].text) { SegmentText(segments[i]) }
            }.single().measure(Constraints(maxWidth = left, maxHeight = constraints.maxHeight))
                .also { left -= it.width }
        }
        val parts = StripParts(leads, updates, dotPlaceable, noticePlaceables + counterPlaceables, more)
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeStrip(parts, segments.size, IntSize(constraints.maxWidth, constraints.maxHeight), gap, dotGap)
        }
    }
}

private class StripParts(
    val leads: List<Placeable>,
    val updates: List<Placeable>,
    val dot: Placeable,
    /** Shown segments by index; hidden counters are absent. */
    val segments: Map<Int, Placeable>,
    val more: Placeable?,
)

/** Declaration order; the update hint and the dot go before the last segment's place, "+N more" at the right end. */
private fun Placeable.PlacementScope.placeStrip(parts: StripParts, count: Int, size: IntSize, gap: Int, dotGap: Int) {
    val height = size.height
    var x = 0
    fun place(p: Placeable, after: Int = gap) {
        p.placeRelative(x, (height - p.height) / 2)
        x += p.width + after
    }
    parts.leads.forEach { place(it) }
    for (i in 0 until count) {
        if (i == count - 1) {
            parts.updates.forEach { place(it) }
            place(parts.dot, if (i in parts.segments) dotGap else gap)
        }
        parts.segments[i]?.let { place(it) }
    }
    parts.more?.let { it.placeRelative(size.width - it.width, (height - it.height) / 2) }
}

/** "+N more" at the right end of the strip; it opens a list of every counter, kept live while open (D44). */
@Composable
private fun MoreButton(hidden: Int, segments: List<StatusSegment>, moved: (@Composable () -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            "+$hidden more",
            color = Tokens.text,
            fontFamily = Tokens.monoFont,
            fontSize = Tokens.hintSize,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
                .clickable(role = Role.Button) { open = !open }
                .testTag("status:more")
                .padding(horizontal = MORE_PADDING, vertical = 1.dp),
        )
        if (open) {
            Popup(popupPositionProvider = AboveAnchor, onDismissRequest = {
                open = false
            }, properties = PopupProperties(focusable = true)) {
                Column(
                    Modifier.background(Tokens.panel, RoundedCornerShape(5.dp)).border(1.dp, Tokens.line, RoundedCornerShape(5.dp))
                        .testTag("status:popover").padding(vertical = 6.dp),
                ) {
                    moved?.let {
                        Box(Modifier.padding(horizontal = 14.dp, vertical = 2.dp)) { it() }
                    }
                    for (seg in segments) {
                        Text(
                            seg.text,
                            color = if (seg.warn) Tokens.warn else Tokens.muted,
                            fontFamily = Tokens.monoFont,
                            fontSize = Tokens.monoSize,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Above the anchor, right edges aligned, kept inside the window. */
private object AboveAnchor : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        (anchorBounds.right - popupContentSize.width).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
        (anchorBounds.top - popupContentSize.height - POPUP_GAP_PX).coerceAtLeast(0),
    )
}

private const val POPUP_GAP_PX = 4
private val MORE_PADDING = 8.dp
private val STRIP_GAP = 18.dp
private val NOTICE_MIN = 280.dp
private val SEGMENT_STYLE = TextStyle(fontFamily = Tokens.monoFont, fontSize = Tokens.hintSize)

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
        modifier = Modifier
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
