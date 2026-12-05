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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.DecodeResult
import app.mqttdiscover.payload.EncodeResult
import app.mqttdiscover.payload.PayloadCodec
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.ConnectionOptions
import app.mqttdiscover.profiles.WillOptions
import app.mqttdiscover.profiles.WillProperties
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.publish.Check
import app.mqttdiscover.ui.theme.Tokens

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

/** "Last Will" (design §3.7, mockup): opt-in, with MQTT 5 properties and delay only on MQTT 5. */
@Composable
internal fun LastWillSettings(state: ProfilesDialogState) {
    val profile = state.selected
    val will = profile.will
    var expanded by remember(profile.id) { mutableStateOf(false) }
    fun set(next: WillOptions) = state.update { it.copy(will = next) }
    ToolButton("Last Will", { expanded = !expanded })
    if (!expanded) return
    Check("Enable Last Will", will.enabled) { set(will.copy(enabled = it)) }
    if (!will.enabled) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Hint("Will topic")
            TextInput(will.topic, { set(will.copy(topic = it)) }, Modifier.fillMaxWidth(), mono = true, tag = "will-topic")
        }
        Column {
            Hint("Encoding")
            ChoiceRow(PayloadEncoding.entries.map { it to it.label }, will.encoding) { next -> convert(will, next)?.let(::set) }
        }
    }
    Hint("Will payload")
    TextInput(will.payload, { set(will.copy(payload = it)) }, Modifier.fillMaxWidth(), mono = true, tag = "will-payload")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint("Will QoS")
        ChoiceRow(Qos.entries.map { it to it.code.toString() }, will.qos) { set(will.copy(qos = it)) }
        Check("Retain Will", will.retain) { set(will.copy(retain = it)) }
    }
    if (profile.version == MqttVersion.V5) WillProperties5(will.properties) { set(will.copy(properties = it)) }
}

/** Re-encodes the Will payload for [next]; null (no change) when its bytes have no form there. */
private fun convert(will: WillOptions, next: PayloadEncoding): WillOptions? {
    val bytes = (PayloadCodec.decode(will.payload, will.encoding, Int.MAX_VALUE) as? DecodeResult.Valid)?.payload ?: return null
    val text = (PayloadCodec.encode(bytes, next) as? EncodeResult.Valid)?.text ?: return null
    return will.copy(payload = text, encoding = next)
}

@Composable
private fun WillProperties5(props: WillProperties, onChange: (WillProperties) -> Unit) {
    Hint("MQTT 5 Will properties")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Will delay (s)", props.delaySeconds ?: -1, Modifier.weight(1f)) {
            onChange(
                props.copy(
                    delaySeconds = it.takeIf { v ->
                        v >=
                            0
                    },
                ),
            )
        }
        NumberField("Message expiry (s)", props.messageExpirySeconds ?: -1, Modifier.weight(1f)) {
            onChange(props.copy(messageExpirySeconds = it.takeIf { v -> v >= 0 }))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WillText("Content type", props.contentType, Modifier.weight(1f)) { onChange(props.copy(contentType = it)) }
        WillText("Response topic", props.responseTopic, Modifier.weight(1f)) { onChange(props.copy(responseTopic = it)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Hint("Payload format indicator")
        ChoiceRow(
            listOf(null to "Omitted", PayloadFormat.UNSPECIFIED to "0 · unspecified", PayloadFormat.UTF_8 to "1 · UTF-8"),
            props.payloadFormat,
        ) {
            onChange(props.copy(payloadFormat = it))
        }
    }
    WillText("Correlation data (Base64)", props.correlationBase64, Modifier.fillMaxWidth()) { onChange(props.copy(correlationBase64 = it)) }
    UserPropertiesField(props.userProperties) { onChange(props.copy(userProperties = it)) }
}

@Composable
private fun WillText(label: String, value: String, modifier: Modifier, change: (String) -> Unit) {
    Column(modifier) {
        Hint(label)
        TextInput(value, change, Modifier.fillMaxWidth(), tag = label)
    }
}

/** One name=value pair per line; the list changes only while every line is a pair. */
@Composable
private fun UserPropertiesField(value: List<UserProperty>, onChange: (List<UserProperty>) -> Unit) {
    var text by remember { mutableStateOf(value.joinToString("\n") { "${it.name}=${it.value}" }) }
    val invalid = text.lines().any { it.isNotBlank() && '=' !in it }
    WillText("User properties (one name=value pair per line)", text, Modifier.fillMaxWidth()) { next ->
        text = next
        val lines = next.lines().filter { it.isNotBlank() }
        if (lines.all { '=' in it }) onChange(lines.map { UserProperty(it.substringBefore('='), it.substringAfter('=')) })
    }
    if (invalid) Hint("Enter each Will user property as name=value.", Tokens.err)
}

@Composable
private fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T, onChange: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, label) -> ToolButton(label, { onChange(value) }, primary = value == selected) }
    }
}
