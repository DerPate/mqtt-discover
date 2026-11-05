package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

/** Session-only secret prompt (agreed layout §14); the value goes to SessionSecrets, never to disk. */
@Composable
fun PasswordPromptContent(
    fileName: String,
    profileName: String,
    error: String?,
    onSubmit: (CharArray) -> Unit,
    onCancel: () -> Unit,
    emptyMessage: String = "Enter the bundle password.",
) {
    var value by remember { mutableStateOf("") }
    var localError by remember(error) { mutableStateOf<String?>(null) }
    val submit = {
        if (value.isEmpty()) {
            localError = emptyMessage
        } else {
            onSubmit(value.toCharArray())
            value = ""
        }
    }
    Column(
        Modifier.fillMaxSize().background(Tokens.panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "Password for $fileName",
            color = Tokens.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
        )
        Text(
            "Needed to connect to $profileName. It is kept in memory until the app closes and is never saved.",
            color = Tokens.muted,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
        )
        TextInput(value, {
            value = it
            localError = null
        }, Modifier.fillMaxWidth(), password = true, tag = "password", onSubmit = submit)
        (localError ?: error)?.let { Text(it, color = Tokens.err, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
            ToolButton("Cancel", onCancel)
            ToolButton("Unlock and connect", submit, primary = true)
        }
    }
}
