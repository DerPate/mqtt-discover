package app.mqttdiscover.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

@Composable
fun LicensesContent(entries: List<LicenseEntry>, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(entries, query) { entries.matching(query) }
    Column(Modifier.fillMaxSize().background(Tokens.panel)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextInput(query, { query = it }, Modifier.weight(1f), placeholder = "Filter by name or license", tag = "licenses-filter")
            Hint("${shown.size} of ${entries.size}")
        }
        HorizontalDivider(color = Tokens.line)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp)) {
            items(shown, key = { it.name }) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        e.name,
                        color = Tokens.text,
                        fontSize = Tokens.monoSize,
                        fontFamily = Tokens.monoFont,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        e.version,
                        color = Tokens.muted,
                        fontSize = Tokens.monoSize,
                        fontFamily = Tokens.monoFont,
                        modifier = Modifier.width(120.dp),
                    )
                    Text(
                        e.license,
                        color = if (e.license ==
                            "Unknown"
                        ) {
                            Tokens.warn
                        } else {
                            Tokens.muted
                        },
                        fontSize = Tokens.monoSize,
                        fontFamily = Tokens.monoFont,
                        modifier = Modifier.width(170.dp),
                    )
                }
            }
        }
        HorizontalDivider(color = Tokens.line)
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f)) {
                Hint(
                    "Read from the dependencies' Maven metadata when the app was built: the SPDX identifier, otherwise the license name as published. Unknown means the metadata names no license.",
                )
            }
            ToolButton("Close", onClose, primary = true)
        }
    }
}
