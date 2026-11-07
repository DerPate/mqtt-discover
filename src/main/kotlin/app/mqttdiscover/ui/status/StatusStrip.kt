package app.mqttdiscover.ui.status

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.grouped
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.theme.Tokens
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
                    "Memory ${PreviewText.sizeLabel(it)} of ${PreviewText.sizeLabel(MEMORY_CEILING)}"
                } ?: "Memory n/a",
            ),
        )
        add(StatusSegment("Display lag ${s.displayLagMs.grouped()} ms"))
        add(StatusSegment("Update every $flushIntervalMs ms"))
    }
}

@Composable
fun StatusStrip(status: StatusCounters, flushIntervalMs: Long, flushed: Boolean, warnings: List<String> = emptyList()) {
    val segments = StatusSegments.of(status, flushIntervalMs, warnings = warnings)
    val dotAlpha by animateFloatAsState(if (flushed) 1f else 0.25f, tween(if (flushed) 0 else flushIntervalMs.toInt()))
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((i, seg) in segments.withIndex()) {
            // Notices come first and take the width the counters leave, so a long path never pushes counters off the strip.
            val notice = i < warnings.size
            val text = @Composable {
                Text(
                    seg.text,
                    modifier = if (notice) Modifier.weight(1f, fill = false) else Modifier,
                    color = if (seg.warn) Tokens.warn else Tokens.muted,
                    fontFamily = Tokens.monoFont,
                    fontSize = Tokens.hintSize,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (i == segments.lastIndex) {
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
