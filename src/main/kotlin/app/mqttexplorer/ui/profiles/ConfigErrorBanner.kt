package app.mqttexplorer.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttexplorer.ui.ToolButton
import app.mqttexplorer.ui.theme.Tokens

@Composable
fun ConfigErrorBanner(message: String, onQuarantine: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Tokens.err.copy(alpha = 0.15f)).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.weight(1f))
        ToolButton("Move the broken file aside and start with no profiles", onQuarantine)
    }
}
