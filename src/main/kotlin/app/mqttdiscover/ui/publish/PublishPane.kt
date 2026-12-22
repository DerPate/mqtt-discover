package app.mqttdiscover.ui.publish

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftValidator
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.TextFormat
import app.mqttdiscover.ui.Check
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.TextInput
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens

data class PublishUiState(
    val draft: PublisherDraft,
    val errors: Map<DraftField, String>,
    val summary: String,
    val canSend: Boolean,
    val result: ResultLine?,
    val target: PublishTarget?,
    val original: ReadOnlyPayload?,
    val editLimitBytes: Int,
    val editRejected: Boolean = false,
    val decodedBytes: Int? = DraftValidator.decodedPayloadBytes(draft),
    val conversionError: String? = null,
    /** File waiting for the replace confirmation (design §3.5), or null. */
    val pendingFile: String? = null,
)

interface PublishActions {
    fun edit(transform: (PublisherDraft) -> PublisherDraft)
    fun switchEncoding(encoding: PayloadEncoding)
    fun send()
    fun loadPayloadFile() {}
    fun openLibrary(mode: LibraryMode) {}
    fun saveDraftAs() {}
    fun confirmPayloadFile() {}
    fun cancelPayloadFile() {}
}

/** Publish tab (spec §5, §14): environment banner, form, MQTT 5 properties and the pinned send bar. */
@Composable
fun PublishPane(state: PublishUiState, actions: PublishActions, onOriginalWrap: (RowWrap) -> Unit = {}) {
    val d = state.draft
    val t = state.target
    Column(Modifier.fillMaxSize()) {
        EnvironmentBanner(t)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolButton("Recent sends…", { actions.openLibrary(LibraryMode.RECENT) })
            ToolButton("Saved messages…", { actions.openLibrary(LibraryMode.SAVED) })
            ToolButton("Save draft as…", actions::saveDraftAs)
        }
        HorizontalDivider(color = Tokens.line)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Label("Topic")
            TextInput(d.topic, { v ->
                actions.edit { it.copy(topic = v) }
            }, Modifier.fillMaxWidth(), placeholder = "plant/line-2/press/cmd", mono = true, tag = "topic")
            Error(state.errors[DraftField.TOPIC])

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Payload")
                val payload = d.payload
                if (payload is DraftPayload.Text || (payload is DraftPayload.Original && payload.payload.size <= state.editLimitBytes)) {
                    Segmented(
                        PayloadEncoding.entries.map {
                            it to it.label
                        },
                        (payload as? DraftPayload.Text)?.format,
                        actions::switchEncoding,
                    )
                }
                ToolButton("Load payload from file…", actions::loadPayloadFile)
                Spacer(Modifier.weight(1f))
                if (!(payload is DraftPayload.Text && payload.text.isEmpty())) {
                    Text(
                        "Empty payload",
                        color = Tokens.accent,
                        fontSize = Tokens.uiSize,
                        fontFamily = Tokens.uiFont,
                        modifier = Modifier.clickable(role = Role.Button) {
                            actions.edit {
                                it.copy(
                                    payload = DraftPayload.Text(
                                        "",
                                        (payload as? DraftPayload.Text)?.format ?: TextFormat.JSON,
                                    ),
                                )
                            }
                        },
                    )
                }
            }
            state.pendingFile?.let { ReplaceFileBanner(actions) }
            when (val payload = d.payload) {
                is DraftPayload.Text -> {
                    PayloadEditor(payload.text) { v -> actions.edit { it.copy(payload = payload.copy(text = v)) } }
                    if (state.editRejected) {
                        val message = if (payload.format.binary) {
                            "Encoded payload exceeds the editor limit."
                        } else {
                            "Payload editing is limited to ${state.editLimitBytes.grouped()} UTF-8 bytes."
                        }
                        Error(message)
                    }
                }

                is DraftPayload.Original -> ReadOnlyPayloadViewer(
                    payload.payload,
                    payload.reason,
                    state.original,
                    state.editLimitBytes,
                    onOriginalWrap,
                )
            }
            Error(state.conversionError ?: state.errors[DraftField.PAYLOAD])

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Label("QoS")
                Segmented(Qos.entries.map { it to it.code.toString() }, d.qos) { q -> actions.edit { it.copy(qos = q) } }
                Check("Retain", d.retain) { r -> actions.edit { it.copy(retain = r) } }
            }
            state.decodedBytes?.let { retainHint(it, d.retain) }?.let { Hint(it) }
            listOf(DraftField.QOS, DraftField.RETAIN, DraftField.SIZE).forEach { Error(state.errors[it]) }

            if ((t?.version ?: MqttVersion.V5) == MqttVersion.V5) {
                PropertiesSection(d.properties, state.errors) { p -> actions.edit { it.copy(properties = p) } }
            } else {
                Hint(
                    "MQTT 5 properties are unavailable on an MQTT 3.1.1 connection. Topic, payload, QoS and retain still work, including clearing a retained message.",
                )
                Error(state.errors[DraftField.USER_PROPERTY])
            }
        }
        state.result?.let { r ->
            HorizontalDivider(color = Tokens.line)
            Text(
                r.text,
                color = when (r.kind) {
                    ResultKind.BUSY -> Tokens.muted
                    ResultKind.OK -> Tokens.ok
                    ResultKind.ERR -> Tokens.err
                },
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        HorizontalDivider(color = Tokens.line)
        Row(
            Modifier.fillMaxWidth().background(Tokens.panel).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(state.summary, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.weight(1f))
            ToolButton("Send", actions::send, primary = true, enabled = state.canSend)
        }
    }
}

/** Live explanation of what the broker does with this payload and retain flag (spec §5). */
fun retainHint(bytes: Int, retain: Boolean): String? = when {
    bytes == 0 && retain ->
        "Empty retained message: clears the retained value on this exact topic. Child topics and local history are not affected."

    bytes == 0 -> "Empty message without retain: an existing retained value on this topic is kept."

    retain -> "The broker keeps this as the retained value for this exact topic."

    else -> null
}

@Composable
private fun EnvironmentBanner(t: PublishTarget?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(if (t?.connected == true) Tokens.ok else Tokens.faint, CircleShape))
        Text(
            buildAnnotatedString {
                append("Publishing to ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(t?.profileName ?: "no environment") }
            },
            color = Tokens.text,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
        )
        if (t != null) {
            Text(t.host, color = Tokens.faint, fontSize = Tokens.monoSize, fontFamily = Tokens.monoFont)
            Text(
                if (t.version == MqttVersion.V5) "MQTT 5" else "MQTT 3.1.1",
                color = Tokens.muted,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
            Text(
                if (t.connected) "Connected" else "Not connected",
                color = Tokens.faint,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
            )
        }
    }
}

@Composable
private fun PayloadEditor(text: String, onChange: (String) -> Unit) {
    val style = TextStyle(color = Tokens.text, fontSize = Tokens.monoSize, fontFamily = Tokens.monoFont)
    BasicTextField(
        value = text,
        onValueChange = onChange,
        textStyle = style,
        cursorBrush = SolidColor(Tokens.text),
        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("payload-editor")
            .background(Tokens.bg, RoundedCornerShape(4.dp)).border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(8.dp),
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) Text("Empty: sends 0 bytes", style = style.copy(color = Tokens.faint))
                inner()
            }
        },
    )
}

@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, value: T?, onChange: (T) -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Row(Modifier.border(1.dp, Tokens.line, shape)) {
        for ((v, label) in options) {
            Text(
                label,
                color = Tokens.text,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.background(
                    if (v ==
                        value
                    ) {
                        Tokens.accentSoft
                    } else {
                        Tokens.hover
                    },
                ).clickable(role = Role.Tab) { onChange(v) }.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** Loading a file would discard the payload in this draft: ask first, as the mockup does. */
@Composable
private fun ReplaceFileBanner(actions: PublishActions) {
    Row(
        Modifier.fillMaxWidth().background(Tokens.hover).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Replace the payload in this draft with the selected file?",
            color = Tokens.text,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.weight(1f),
        )
        ToolButton("Replace", actions::confirmPayloadFile, primary = true)
        ToolButton("Cancel", actions::cancelPayloadFile)
    }
}
