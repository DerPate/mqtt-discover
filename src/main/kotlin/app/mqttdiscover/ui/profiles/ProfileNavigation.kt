package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.ProfileTransfer
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.WillProperties
import app.mqttdiscover.tls.FileCheck
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

@Composable
internal fun ProfileList(state: ProfilesDialogState, onImport: () -> Unit, onExport: () -> Unit) {
    Column(Modifier.width(240.dp).fillMaxHeight().background(Tokens.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Column(Modifier.weight(1f)) {
            state.profiles.forEach { p ->
                val current = p.id == state.selected.id
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (current) Tokens.accentSoft else Tokens.bg, RoundedCornerShape(4.dp))
                        .selectable(current, onClick = { state.select(p.id) }, role = Role.Tab)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            p.name,
                            color = Tokens.text,
                            fontSize = Tokens.uiSize,
                            fontFamily = Tokens.uiFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (state.isActive(p.id)) Dot(Tokens.accent, "active")
                    }
                    Text(
                        "${p.host}:${p.port}",
                        color = Tokens.faint,
                        fontSize = Tokens.hintSize,
                        fontFamily = Tokens.monoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        ButtonRow("New" to state::newProfile, "Duplicate" to state::duplicate, "Delete" to state::delete)
        ButtonRow("Import…" to onImport, "Export…" to onExport)
    }
}

@Composable
private fun ButtonRow(vararg buttons: Pair<String, () -> Unit>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        buttons.forEach { (label, onClick) -> ToolButton(label, onClick, Modifier.weight(1f), sidePadding = 4.dp) }
    }
}

@Composable
private fun Dot(color: Color, description: String) {
    Box(Modifier.size(7.dp).background(color, CircleShape).semantics { contentDescription = description })
}

@Composable
internal fun ProfileTabs(state: ProfilesDialogState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        ProfileTab.entries.forEach { t ->
            Column(Modifier.width(IntrinsicSize.Max).selectable(t == state.tab, onClick = { state.tab = t }, role = Role.Tab)) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        t.label,
                        color = if (t == state.tab) Tokens.text else Tokens.muted,
                        fontSize = Tokens.uiSize,
                        fontFamily = Tokens.uiFont,
                    )
                    if (t == state.errorTab) Dot(Tokens.err, "has an error")
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (t == state.tab) Tokens.accent else Tokens.panel))
            }
        }
    }
    HorizontalDivider(color = Tokens.line)
}
