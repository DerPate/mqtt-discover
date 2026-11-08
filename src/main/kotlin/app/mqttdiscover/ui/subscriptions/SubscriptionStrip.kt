package app.mqttdiscover.ui.subscriptions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.SubscriptionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.profiles.QosPicker
import app.mqttdiscover.ui.theme.Tokens

/** Session-only filter strip (agreed layout §14). [onAdd] returns `null` on acceptance, otherwise the error to show. */
@Composable
fun SubscriptionStrip(subscriptions: List<SubscriptionState>, onAdd: (SubscriptionSpec) -> String?, onRemove: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf("") }
    var qos by rememberSaveable { mutableStateOf(Qos.AT_LEAST_ONCE) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    FlowRow(
        Modifier.fillMaxWidth().background(Tokens.panel).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Subscriptions", color = Tokens.muted, fontWeight = FontWeight.Medium, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        if (!open) {
            val active = subscriptions.count { it.status is SubscriptionStatus.Active }
            val failed = subscriptions.count { it.status is SubscriptionStatus.Failed || it.status is SubscriptionStatus.RemoveFailed }
            Text(
                buildAnnotatedString {
                    append("${subscriptions.size} filters · $active active")
                    if (failed > 0) withStyle(SpanStyle(color = Tokens.err)) { append(" · $failed failed") }
                },
                color = Tokens.muted,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
            )
        } else {
            subscriptions.forEach { Chip(it, onRemove) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val submit = {
                    error = onAdd(SubscriptionSpec(filter.trim(), qos))
                    if (error == null) filter = ""
                }
                TextInput(
                    filter,
                    {
                        filter = it
                        error = null
                    },
                    Modifier.width(
                        300.dp,
                    ),
                    placeholder = "Add filter, e.g. plant/+/press/#",
                    mono = true,
                    tag = "new-filter",
                    onSubmit = submit,
                )
                QosPicker(qos) { qos = it }
                ToolButton("Subscribe", submit)
            }
            error?.let { Text(it, color = Tokens.err, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }
        }
        Spacer(Modifier.weight(1f))
        ToolButton(if (open) "Hide" else "Show", { open = !open })
    }
}

@Composable
private fun Chip(s: SubscriptionState, onRemove: (String) -> Unit) {
    val (color, label) = when (val st = s.status) {
        is SubscriptionStatus.Active -> Tokens.ok to "✓ active"
        SubscriptionStatus.Pending -> Tokens.warn to "… pending"
        is SubscriptionStatus.Failed -> Tokens.err to "✕ ${st.reason}"
        SubscriptionStatus.NotSubscribed -> Tokens.faint to "not subscribed"
        SubscriptionStatus.Removing -> Tokens.warn to "… removing"
        is SubscriptionStatus.RemoveFailed -> Tokens.err to "✕ still subscribed: ${st.reason}"
    }
    Row(
        Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(s.spec.filter, color = Tokens.text, fontSize = Tokens.monoSize, fontFamily = Tokens.monoFont)
        Text("QoS ${s.spec.qos.code}", color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        Text(label, color = color, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        ToolButton("×", { onRemove(s.spec.filter) }, Modifier.background(Color.Transparent))
    }
}
