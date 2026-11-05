package app.mqttdiscover.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.Tokens

enum class RightTab { INSPECT, PUBLISH }

/** Right pane with the agreed Inspect and Publish tabs (spec §14). */
@Composable
fun RightPane(tab: RightTab, onTab: (RightTab) -> Unit, inspect: @Composable () -> Unit, publish: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().background(Tokens.panel)) {
            for ((t, label) in listOf(RightTab.INSPECT to "Inspect", RightTab.PUBLISH to "Publish")) {
                Column(Modifier.width(IntrinsicSize.Max).clickable(role = Role.Tab) { onTab(t) }) {
                    Text(
                        label,
                        color = if (t ==
                            tab
                        ) {
                            Tokens.text
                        } else {
                            Tokens.muted
                        },
                        fontSize = Tokens.uiSize,
                        fontFamily = Tokens.uiFont,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (t == tab) Tokens.accent else Tokens.panel))
                }
            }
        }
        HorizontalDivider(color = Tokens.line)
        Box(Modifier.weight(1f).fillMaxWidth()) { if (tab == RightTab.INSPECT) inspect() else publish() }
    }
}
