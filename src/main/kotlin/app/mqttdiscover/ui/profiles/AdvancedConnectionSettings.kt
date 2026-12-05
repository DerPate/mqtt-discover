package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.ConnectionOptions
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.publish.Check

@Composable
internal fun AdvancedConnectionSettings(state: ProfilesDialogState) {
    val profile = state.selected
    val options = profile.options
    var expanded by remember(profile.id) { mutableStateOf(false) }
    fun set(next: ConnectionOptions) = state.update { it.copy(options = next) }
    ToolButton("Advanced connection settings", { expanded = !expanded })
    if (!expanded) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Keepalive (s)", options.keepAliveSeconds.toLong(), Modifier.weight(1f)) {
            set(options.copy(keepAliveSeconds = it.asInt()))
        }
        NumberField("Connection timeout (s)", options.connectTimeoutSeconds.toLong(), Modifier.weight(1f)) {
            set(options.copy(connectTimeoutSeconds = it.asInt()))
        }
    }
    Check("Automatic reconnect", options.autoReconnect) { set(options.copy(autoReconnect = it)) }
    if (options.autoReconnect) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Attempts", options.reconnectAttempts.toLong(), Modifier.weight(1f)) {
                set(options.copy(reconnectAttempts = it.asInt()))
            }
            NumberField("Initial delay (s)", options.initialDelaySeconds.toLong(), Modifier.weight(1f)) {
                set(options.copy(initialDelaySeconds = it.asInt()))
            }
            NumberField("Maximum delay (s)", options.maxDelaySeconds.toLong(), Modifier.weight(1f)) {
                set(options.copy(maxDelaySeconds = it.asInt()))
            }
        }
    }
    if (profile.version == MqttVersion.V5) {
        Check("Clean start", options.cleanStart) { set(options.copy(cleanStart = it)) }
        NumberField("Session expiry (s)", options.sessionExpirySeconds, Modifier.fillMaxWidth()) {
            set(options.copy(sessionExpirySeconds = it))
        }
    } else {
        Check("Clean session", options.cleanSession) { set(options.copy(cleanSession = it)) }
    }
}

private fun Long.asInt() = if (this <= Int.MAX_VALUE) toInt() else Int.MAX_VALUE

@Composable
private fun NumberField(label: String, value: Long, modifier: Modifier, change: (Long) -> Unit) {
    Column(modifier) {
        Hint(label)
        TextInput(if (value < 0) "" else value.toString(), { input ->
            if (input.isEmpty()) change(-1) else input.toLongOrNull()?.takeIf { it >= 0 }?.let(change)
        }, Modifier.fillMaxWidth(), tag = label)
    }
}
