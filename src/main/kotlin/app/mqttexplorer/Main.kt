package app.mqttexplorer

import androidx.compose.material3.Text
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.mqttexplorer.ui.AppWindowContent
import app.mqttexplorer.ui.theme.AppTheme

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "MQTT Explorer",
        state = rememberWindowState(size = DpSize(1600.dp, 900.dp)),
    ) {
        AppTheme {
            AppWindowContent(
                topBar = { Text("MQTT Explorer") },
                subscriptions = {},
                left = {},
                right = {},
                status = {},
            )
        }
    }
}
