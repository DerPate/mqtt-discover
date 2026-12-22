package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.SearchState
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.theme.Tokens
import java.time.ZoneId

/** View modes, find, size and copy above the payload. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewerToolbar(
    shown: MessageRecord,
    view: PayloadView,
    search: SearchState,
    actions: InspectActions,
    zone: ZoneId,
    mode: ViewMode,
    compare: CompareView,
    query: String,
    folding: JsonFolding?,
    saveInline: Boolean,
) {
    // Wraps in a narrow pane rather than cutting the size info (D44, mockup .vtool).
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val binary = (view as? PayloadView.Bytes)?.binary == true
        Segmented(mode, binary, actions::setMode)
        if (mode == ViewMode.CHANGES) {
            ChangesToolbar(compare, zone, actions)
            return@FlowRow
        }
        // Search reads text; binary-pattern search is follow-up scope (design §3.5).
        if (view !is PayloadView.Bytes) {
            TextInput(query, actions::find, Modifier.width(130.dp), placeholder = "Find in payload", tag = "find")
            searchInfo(search, query)?.let {
                Text(it, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        if (saveInline) ToolButton("Save original payload…", { actions.saveOriginal(shown) }, enabled = shown.payload != null)
        SizeInfo(view, shown)
        if (folding != null && folding.blocks.count > 1) {
            ToolButton(if (folding.rows.anyFolded) "Expand all" else "Collapse all", folding::toggleAll)
        }
        Tooltip("Copies the whole payload, folded or not") {
            ToolButton("Copy all", actions::copyAll, enabled = view is PayloadView.Ready)
        }
    }
}

/** "25.0 MB · 1,562,493 rows" or "120 B · 3 lines" for whatever the viewer currently shows. */
@Composable
private fun SizeInfo(view: PayloadView, shown: MessageRecord) {
    val unit = when (view) {
        is PayloadView.Bytes -> "${view.rows.rowCount.grouped()} rows"

        is PayloadView.Ready -> if (view.gutter == GutterMode.BYTE_OFFSETS) {
            "${view.index.rowCount.grouped()} rows"
        } else {
            "${view.index.lineCount.grouped()} ${plural(view.index.lineCount.toLong(), "line", "lines")}"
        }

        else -> return
    }
    Text(
        "${PreviewText.sizeLabel(shown.payloadSize.toLong())} · $unit",
        color = Tokens.faint,
        fontSize = Tokens.hintSize,
        fontFamily = Tokens.uiFont,
        maxLines = 1,
    )
}

private fun searchInfo(search: SearchState, query: String): String? {
    if (query.isEmpty()) return null
    return when (search) {
        SearchState.Idle -> null

        SearchState.Running -> "Searching in the background…"

        is SearchState.Done -> {
            val n = search.result.total
            when {
                n == 0 -> "No matches"
                search.result.truncated -> "${n.grouped()}+ matches"
                else -> "${n.grouped()} ${plural(n.toLong(), "match", "matches")}"
            }
        }
    }
}

/** Raw and Formatted would be lossy for a [binary] payload: they are disabled, and its Hex rows count as Hex. */
@Composable
private fun Segmented(mode: ViewMode, binary: Boolean, onChange: (ViewMode) -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    val textView = mode == ViewMode.RAW || mode == ViewMode.FORMATTED
    val shown = if (binary && textView) ViewMode.HEX else mode
    Row(Modifier.border(1.dp, Tokens.line, shape)) {
        for ((m, label) in VIEW_MODES) {
            val enabled = !binary || (m != ViewMode.RAW && m != ViewMode.FORMATTED)
            Text(
                label,
                color = if (enabled) Tokens.text else Tokens.faint,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.background(if (m == shown) Tokens.accentSoft else Tokens.hover)
                    .clickable(enabled = enabled, role = Role.Tab) { onChange(m) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

private val VIEW_MODES = listOf(
    ViewMode.RAW to "Raw",
    ViewMode.FORMATTED to "Formatted",
    ViewMode.HEX to "Hex",
    ViewMode.BASE64 to "Base64",
    ViewMode.CHANGES to "Changes",
)

/** Info line and Copy diff of the Changes view (design §5.1); replaces the find field and Copy all. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ChangesToolbar(compare: CompareView, zone: ZoneId, actions: InspectActions) {
    Spacer(Modifier.weight(1f))
    if (compare is CompareView.Ready) {
        Text(changesInfo(compare, zone), color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont, maxLines = 1)
    }
    ToolButton("Copy diff", actions::copyDiff, enabled = compare is CompareView.Ready)
}

internal fun changesInfo(v: CompareView.Ready, zone: ZoneId): String {
    if (v.result.identical) return "The two messages are identical."
    val against = if (v.against == CompareAgainst.BASE) "vs base" else "vs previous"
    val n = v.result.changedLines.toLong()
    val json = if (v.formattedJson) " · JSON formatted" else ""
    return "$against · ${v.from.clock(zone)} → ${v.to.clock(zone)} · ${n.grouped()} ${plural(n, "line", "lines")} changed$json"
}
