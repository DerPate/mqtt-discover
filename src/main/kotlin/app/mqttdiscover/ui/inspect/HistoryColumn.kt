package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.runtime.SelectionSnapshot
import app.mqttdiscover.ui.theme.Tokens
import java.time.ZoneId

/** Per-topic history, newest first; clicking an entry pins it (spec §5, §14). */
@Composable
fun HistoryColumn(s: SelectionSnapshot, zone: ZoneId, onPin: (Long) -> Unit, onFollowLatest: () -> Unit) {
    Column(Modifier.width(190.dp).fillMaxHeight()) {
        Text(
            "History · ${s.history.size} kept · oldest ${s.historyOldestAt?.clock(zone) ?: "–"}",
            color = Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
        HorizontalDivider(color = Tokens.line)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(s.history, key = { it.receiveId }) { e ->
                val current = e.receiveId == s.shown?.receiveId
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (current) Tokens.accentSoft else Tokens.bg)
                        .clickable(role = Role.Button) { onPin(e.receiveId) }
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(e.receivedAt.clock(zone), color = Tokens.text, fontSize = Tokens.hintSize, fontFamily = Tokens.monoFont)
                    Text(
                        PreviewText.sizeLabel(e.size.toLong()) + if (e.retain) " · R" else "",
                        color = Tokens.faint,
                        fontSize = Tokens.hintSize,
                        fontFamily = Tokens.monoFont,
                    )
                }
            }
        }
        HorizontalDivider(color = Tokens.line)
        Text(
            "Follow latest",
            color = if (s.pinned) Tokens.accent else Tokens.faint,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.clickable(
                enabled = s.pinned,
                role = Role.Button,
                onClick = onFollowLatest,
            ).padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
