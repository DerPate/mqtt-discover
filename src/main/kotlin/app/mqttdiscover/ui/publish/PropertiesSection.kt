package app.mqttdiscover.ui.publish

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.publisher.CorrelationEncoding
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.PayloadFormatChoice
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

/** Collapsible MQTT 5 PUBLISH properties (spec §5 table); open when the draft already carries any of them. */
@Composable
fun PropertiesSection(p: DraftProperties, errors: Map<DraftField, String>, onChange: (DraftProperties) -> Unit) {
    val hasAny = p.userProperties.isNotEmpty() || p.contentType.isNotEmpty() || p.payloadFormat != PayloadFormatChoice.OMITTED ||
        p.expiryEnabled || p.responseTopic.isNotEmpty() || p.hasCorrelationData
    var open by remember { mutableStateOf(hasAny) }
    if (hasAny && !open) open = true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            (if (open) "▾ " else "▸ ") + "MQTT 5 properties",
            color = Tokens.text,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.clickable(role = Role.Button) { open = !open },
        )
        if (!open) return@Column
        Label("User properties", "· order and duplicate names are kept")
        p.userProperties.forEachIndexed { i, u ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(u.name, { v ->
                    onChange(p.copy(userProperties = p.userProperties.replace(i, u.copy(name = v))))
                }, Modifier.weight(1f), placeholder = "Name", tag = "up-name-$i")
                TextInput(u.value, { v ->
                    onChange(p.copy(userProperties = p.userProperties.replace(i, u.copy(value = v))))
                }, Modifier.weight(1f), placeholder = "Value", tag = "up-value-$i")
                ToolButton("×", { onChange(p.copy(userProperties = p.userProperties.filterIndexed { k, _ -> k != i })) })
            }
        }
        ToolButton("Add property", { onChange(p.copy(userProperties = p.userProperties + UserProperty("", ""))) })
        Error(errors[DraftField.USER_PROPERTY])

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Label("Content type")
                TextInput(p.contentType, {
                    onChange(p.copy(contentType = it))
                }, Modifier.fillMaxWidth(), placeholder = "application/json", tag = "content-type")
                Error(errors[DraftField.CONTENT_TYPE])
            }
            Column(Modifier.weight(1f)) {
                Label("Payload format indicator")
                Select(
                    p.payloadFormat,
                    listOf(
                        PayloadFormatChoice.OMITTED to "Omitted",
                        PayloadFormatChoice.UNSPECIFIED to "0 · unspecified bytes",
                        PayloadFormatChoice.UTF_8 to "1 · UTF-8",
                    ),
                ) { onChange(p.copy(payloadFormat = it)) }
            }
        }

        Label("Message expiry")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Check("Set expiry", p.expiryEnabled) { onChange(p.copy(expiryEnabled = it)) }
            if (p.expiryEnabled) {
                TextInput(p.expiryText, {
                    onChange(p.copy(expiryText = it))
                }, Modifier.width(120.dp), mono = true, tag = "expiry")
            }
            Hint("seconds · not set means no expiry, 0 expires immediately")
        }
        if (p.expiryCopiedFromReceived &&
            p.expiryEnabled
        ) {
            Hint("Copied from a received message. The broker may already have reduced it; it is sent as a new interval.")
        }
        Error(errors[DraftField.EXPIRY])

        Label("Response topic")
        TextInput(p.responseTopic, { onChange(p.copy(responseTopic = it)) }, Modifier.fillMaxWidth(), mono = true, tag = "response-topic")
        Error(errors[DraftField.RESPONSE_TOPIC])

        Label("Correlation data")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(p.correlationText, {
                onChange(p.copy(correlationText = it, copiedEmptyCorrelation = false))
            }, Modifier.weight(1f), mono = true, tag = "correlation")
            Select(p.correlationEncoding, listOf(CorrelationEncoding.UTF8 to "UTF-8 text", CorrelationEncoding.BASE64 to "Base64 bytes")) {
                onChange(p.copy(correlationEncoding = it))
            }
        }
        Error(errors[DraftField.CORRELATION])
    }
}

private fun <T> List<T>.replace(i: Int, v: T): List<T> = mapIndexed { k, old -> if (k == i) v else old }

@Composable
internal fun Label(text: String, faint: String? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, color = Tokens.muted, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        if (faint != null) Text(faint, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
    }
}

@Composable
internal fun Error(text: String?) {
    if (text != null) Text(text, color = Tokens.err, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
}

@Composable
internal fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The row is the toggle; the Checkbox only draws, so it adds no 48 dp touch target of its own.
    Row(
        Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}

@Composable
private fun <T> Select(value: T, options: List<Pair<T, String>>, onChange: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        ToolButton(options.first { it.first == value }.second + " ▾", { expanded = true })
        DropdownMenu(expanded, { expanded = false }) {
            for ((v, label) in options) {
                DropdownMenuItem(text = { Text(label, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }, onClick = {
                    expanded = false
                    onChange(v)
                })
            }
        }
    }
}
