package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mqttdiscover.runtime.BaseEntry
import app.mqttdiscover.runtime.HistoryEntry
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.FoldButton
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import java.time.ZoneId

/** What the history column can ask for; [setBase] comes from an entry's secondary-click menu (design §5.2). */
class HistoryActions(val pin: (Long) -> Unit, val setBase: (Long) -> Unit, val clearBase: () -> Unit)

/**
 * Per-topic history, newest first; clicking an entry pins it (spec §5, §14). The comparison base sits in a fixed slot
 * above the list, and in the Changes view ([markPrevious]) the entry the shown message is compared with is marked.
 */
@Composable
fun HistoryColumn(
    s: SelectionSnapshot,
    zone: ZoneId,
    actions: HistoryActions,
    markPrevious: Boolean = false,
    /** Narrow column with two-line entries (D44). */
    compact: Boolean = false,
    /** Folds history to its rail; null shows no fold button. */
    onFold: (() -> Unit)? = null,
) {
    Column(Modifier.width(if (compact) 124.dp else 190.dp).fillMaxHeight().testTag("history-column")) {
        s.base?.let { BaseSlot(it, zone, actions.clearBase) }
        Row(Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "History · ${s.history.size} kept · oldest ${s.historyOldestAt?.clock(zone) ?: "–"}",
                color = Tokens.faint,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.weight(1f),
            )
            onFold?.let { FoldButton("history:fold", "Hide history", it) }
        }
        HorizontalDivider(color = Tokens.line)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(s.history, key = { it.receiveId }) { e ->
                val previous = markPrevious && e.receiveId == s.previousReceiveId
                HistoryRow(e, current = e.receiveId == s.shown?.receiveId, previous, zone, actions, compact)
            }
        }
    }
}

@Composable
private fun HistoryRow(e: HistoryEntry, current: Boolean, previous: Boolean, zone: ZoneId, actions: HistoryActions, compact: Boolean) {
    ContextMenuArea(items = { listOf(ContextMenuItem("Compare with…") { actions.setBase(e.receiveId) }) }) {
        Row(
            Modifier.fillMaxWidth()
                .background(if (current) Tokens.accentSoft else Tokens.bg)
                .clickable(role = Role.Button) { actions.pin(e.receiveId) }
                .testTag("history:${e.receiveId}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(3.dp).height(18.dp)
                    .then(if (previous) Modifier.background(Tokens.muted).testTag("history:${e.receiveId}:previous") else Modifier),
            )
            val padding = Modifier.weight(1f).padding(start = 7.dp, end = 10.dp, top = 3.dp, bottom = 3.dp)
            val time = @Composable {
                Text(e.receivedAt.clock(zone), color = Tokens.text, fontSize = Tokens.hintSize, fontFamily = Tokens.monoFont)
            }
            val size = @Composable {
                Text(
                    PreviewText.sizeLabel(e.size.toLong()) + if (e.retain) " · R" else "",
                    color = Tokens.faint,
                    fontSize = Tokens.hintSize,
                    fontFamily = Tokens.monoFont,
                )
            }
            if (compact) {
                Column(padding) {
                    time()
                    size()
                }
            } else {
                Row(padding, horizontalArrangement = Arrangement.SpaceBetween) {
                    time()
                    size()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BaseSlot(b: BaseEntry, zone: ZoneId, onClear: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(6.dp).border(1.dp, Tokens.accent, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Text("Base · pinned", color = Tokens.accent, fontSize = 10.5.sp, fontFamily = Tokens.uiFont)
        Text(
            "${b.receivedAt.clock(zone)} · ${PreviewText.sizeLabel(b.size.toLong())}",
            color = Tokens.text,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.monoFont,
        )
        // Wraps in the narrow column (D44): the button moves below the note instead of being squeezed.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (!b.stillInHistory) {
                Text("no longer in history", color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
            }
            Spacer(Modifier.weight(1f))
            ToolButton("Clear base", onClear)
        }
    }
    HorizontalDivider(color = Tokens.line)
}
