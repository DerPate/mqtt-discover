package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

/** Below this pane width, secondary actions go into More ▾ and history entries take two lines (D44). */
internal val INSPECT_COMPACT_BELOW = 760.dp
private val HISTORY_FOLD_BELOW = 560.dp

/** The user's [choice] wins; without one, history starts folded in a pane narrower than 560 dp (D44). */
internal fun historyFolded(choice: Boolean?, paneWidth: Dp): Boolean = choice ?: (paneWidth < HISTORY_FOLD_BELOW)

internal class MoreEntry(val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

@Composable
internal fun MoreMenu(entries: List<MoreEntry>) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton("More ▾", { open = true })
        DropdownMenu(open, { open = false }) {
            for (e in entries) {
                DropdownMenuItem(
                    text = { Text(e.label, fontFamily = Tokens.uiFont, fontSize = Tokens.uiSize) },
                    enabled = e.enabled,
                    onClick = {
                        open = false
                        e.onClick()
                    },
                )
            }
        }
    }
}
