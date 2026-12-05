package app.mqttdiscover.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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

private const val MAX_PORT_DIGITS = 5

private val SECURITY_HINTS = mapOf(
    SecurityMode.NONE to "Unencrypted: anyone on the network can read the traffic.",
    SecurityMode.TLS to "Encrypted; the broker proves its identity, the client does not use a certificate.",
    SecurityMode.MTLS to "Encrypted; broker and client both prove their identity with certificates.",
)

@Composable
fun ProfilesDialogContent(
    state: ProfilesDialogState,
    configFile: Path,
    onPickFile: (FileField) -> Path?,
    onCancel: () -> Unit,
    onSave: (List<EnvironmentProfile>) -> Unit,
    chooseImport: () -> Path? = { null },
    chooseExport: (suggested: String) -> Path? = { null },
) {
    val transfer = remember(state) { ProfileTransferState(state) }
    val scope = rememberCoroutineScope()
    transfer.preview?.let {
        ImportPreviewContent(transfer, it)
        return
    }
    if (transfer.exporting) {
        ExportProfilesContent(transfer, state.profiles.map { it.id to it.name }) {
            val path = chooseExport("profiles.json") ?: return@ExportProfilesContent
            scope.launch(Dispatchers.IO) { transfer.export(path) }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(Tokens.panel)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            ProfileList(state, onImport = {
                chooseImport()?.let { path ->
                    scope.launch { transfer.show(path, withContext(Dispatchers.IO) { ProfileTransfer.read(path) }) }
                }
            }, onExport = transfer::openExport)
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.error?.let { Text(it, color = Tokens.err, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont) }
                ProfileForm(state, onPickFile)
            }
        }
        HorizontalDivider(color = Tokens.line)
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The hint takes the space the buttons leave, so a long path wraps instead of squeezing them.
            Box(Modifier.weight(1f)) { Hint("Saved to $configFile. No messages, passwords, or keys are stored.") }
            ToolButton("Cancel", onCancel)
            ToolButton("Save", { state.save()?.let(onSave) }, primary = true)
        }
    }
}

@Composable
private fun ProfileList(state: ProfilesDialogState, onImport: () -> Unit, onExport: () -> Unit) {
    Column(Modifier.width(220.dp).fillMaxHeight().background(Tokens.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Column(Modifier.weight(1f)) {
            state.profiles.forEach { p ->
                val current = p.id == state.selected.id
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (current) Tokens.accentSoft else Tokens.bg, RoundedCornerShape(4.dp))
                        .selectable(current, onClick = { state.select(p.id) }, role = Role.Tab)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(
                        p.name + if (state.isActive(p.id)) " · active" else "",
                        color = Tokens.text,
                        fontSize = Tokens.uiSize,
                        fontFamily = Tokens.uiFont,
                    )
                    Text("${p.host}:${p.port}", color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.monoFont)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolButton("New", state::newProfile)
            ToolButton("Duplicate", state::duplicate)
            ToolButton("Delete", state::delete)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolButton("Import profiles…", onImport)
            ToolButton("Export profiles…", onExport)
        }
    }
}

@Composable
private fun ProfileForm(state: ProfilesDialogState, onPickFile: (FileField) -> Path?) {
    val p = state.selected
    Section("Connection") {
        Labeled("Name") { TextInput(p.name, { v -> state.update { it.copy(name = v) } }, Modifier.fillMaxWidth()) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Labeled("Broker host") {
                    TextInput(p.host, { v -> state.update { it.copy(host = v.trim()) } }, Modifier.fillMaxWidth(), mono = true)
                }
            }
            Column(Modifier.width(110.dp)) {
                Labeled("Port") {
                    TextInput(
                        if (p.port ==
                            0
                        ) {
                            ""
                        } else {
                            p.port.toString()
                        },
                        { v ->
                            state.update {
                                it.copy(
                                    port =
                                    v.filter(Char::isDigit).take(MAX_PORT_DIGITS).toIntOrNull() ?: 0,
                                )
                            }
                        },
                        Modifier.fillMaxWidth(),
                        mono = true,
                    )
                }
            }
        }
        Labeled("Client ID") {
            TextInput(p.clientId, { v -> state.update { it.copy(clientId = v) } }, Modifier.fillMaxWidth(), mono = true)
        }
        ProtocolChoice(state)
        Hint("Used as chosen; the connection never falls back to another version.")
        Labeled("Transport") {
            Radios(listOf("TCP" to false, "WebSocket" to true), p.transport is Transport.WebSocket, state::setWebSocket)
        }
        (p.transport as? Transport.WebSocket)?.let { ws ->
            Labeled("Path") { TextInput(ws.path, state::setPath, Modifier.fillMaxWidth(), mono = true) }
        }
    }
    Section("Security") {
        Radios(
            listOf("None" to SecurityMode.NONE, "TLS" to SecurityMode.TLS, "mTLS (client certificate)" to SecurityMode.MTLS),
            p.security,
            state::setSecurity,
        )
        Hint(SECURITY_HINTS.getValue(p.security))
    }
    if (p.security != SecurityMode.NONE) {
        Section("Server trust") {
            val caFile = (p.trust ?: TrustConfig.CaFile(Path.of(""))) as? TrustConfig.CaFile
            Radios(listOf("CA certificate file" to true, "Operating system trust store" to false), caFile != null) { file ->
                state.update { it.copy(trust = if (file) TrustConfig.CaFile(Path.of("")) else TrustConfig.SystemStore) }
            }
            if (caFile != null) {
                FileInput("CA certificate (PEM)", caFile.path, state.fileChecks[FileField.CA], { onPickFile(FileField.CA) }) { path ->
                    state.update { it.copy(trust = TrustConfig.CaFile(path)) }
                }
            }
            Hint("The broker's certificate and host name are always verified.")
        }
    }
    if (p.security == SecurityMode.MTLS) {
        Section("Client certificate (mTLS)") {
            val id = p.identity ?: IdentityReference.PemFiles(Path.of(""), Path.of(""))
            Radios(
                listOf("Certificate and key files (PEM)" to true, "PKCS#12 / PFX bundle" to false),
                id is IdentityReference.PemFiles,
            ) { pem ->
                state.update {
                    it.copy(
                        identity = if (pem) {
                            IdentityReference.PemFiles(
                                Path.of(""),
                                Path.of(""),
                            )
                        } else {
                            IdentityReference.Pkcs12(Path.of(""), null)
                        },
                    )
                }
            }
            when (id) {
                is IdentityReference.PemFiles -> {
                    FileInput("Certificate or chain", id.certificateChain, state.fileChecks[FileField.CERT], {
                        onPickFile(FileField.CERT)
                    }) { path ->
                        state.update { it.copy(identity = id.copy(certificateChain = path)) }
                    }
                    FileInput("Private key", id.privateKey, state.fileChecks[FileField.KEY], { onPickFile(FileField.KEY) }) { path ->
                        state.update { it.copy(identity = id.copy(privateKey = path)) }
                    }
                }

                is IdentityReference.Pkcs12 -> {
                    FileInput("Bundle file", id.bundle, state.fileChecks[FileField.PFX], { onPickFile(FileField.PFX) }) { path ->
                        state.update { it.copy(identity = id.copy(bundle = path)) }
                    }
                    Labeled("Identity in bundle") {
                        TextInput(id.alias.orEmpty(), { v ->
                            state.update { it.copy(identity = id.copy(alias = v.ifBlank { null })) }
                        }, Modifier.fillMaxWidth(), mono = true, placeholder = "Leave empty if the bundle holds one identity")
                    }
                }
            }
            Hint("Only file paths are saved. Keys and passwords stay in their files and are asked for each session.")
        }
    }
    Section("Username (optional)") {
        TextInput(p.username.orEmpty(), { v ->
            state.update { it.copy(username = v.ifBlank { null }) }
        }, Modifier.fillMaxWidth(), placeholder = "Leave empty if the broker needs no login")
        if (p.username != null) Hint("The password is asked when connecting.")
    }
    AdvancedConnectionSettings(state)
    LastWillSettings(state)
    Section("Subscriptions") {
        p.subscriptions.forEachIndexed { i, s ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextInput(s.filter, { v ->
                    state.update { it.copy(subscriptions = it.subscriptions.replace(i, s.copy(filter = v))) }
                }, Modifier.weight(1f), mono = true)
                QosPicker(s.qos) { q -> state.update { it.copy(subscriptions = it.subscriptions.replace(i, s.copy(qos = q))) } }
                ToolButton("×", { state.update { it.copy(subscriptions = it.subscriptions.filterIndexed { j, _ -> j != i }) } })
            }
        }
        Row {
            ToolButton("Add filter", {
                state.update { it.copy(subscriptions = it.subscriptions + SubscriptionSpec("", Qos.AT_MOST_ONCE)) }
            })
        }
        Hint("Subscribed automatically after each connect.")
    }
}

private fun <T> List<T>.replace(i: Int, v: T) = mapIndexed { j, x -> if (j == i) v else x }

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = Tokens.text, fontWeight = FontWeight.SemiBold, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        content()
    }
}

/** MQTT 3.1.1 has no Will properties: switching asks before removing them (mockup), never drops them silently. */
@Composable
private fun ProtocolChoice(state: ProfilesDialogState) {
    val profile = state.selected
    var confirming by remember(profile.id) { mutableStateOf(false) }
    Labeled("Protocol") {
        Radios(listOf("MQTT 5" to MqttVersion.V5, "MQTT 3.1.1" to MqttVersion.V3_1_1), profile.version) { v ->
            if (v == MqttVersion.V3_1_1 && !profile.will.properties.isEmpty) {
                confirming = true
            } else {
                state.update { it.copy(version = v) }
            }
        }
    }
    if (confirming) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint("Switch to MQTT 3.1.1 and remove MQTT 5 Will properties and delay?", Tokens.text)
            ToolButton("Switch and remove", {
                confirming = false
                state.update { it.copy(version = MqttVersion.V3_1_1, will = it.will.copy(properties = WillProperties())) }
            }, primary = true)
            ToolButton("Keep MQTT 5", { confirming = false })
        }
    }
}

@Composable
private fun Labeled(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = Tokens.muted, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        content()
    }
}

@Composable
private fun <T> Radios(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        options.forEach { (label, value) ->
            Text(
                (if (value == selected) "◉ " else "○ ") + label,
                color = Tokens.text,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.selectable(value == selected, onClick = { onSelect(value) }, role = Role.RadioButton),
            )
        }
    }
}

@Composable
fun QosPicker(qos: Qos, onChange: (Qos) -> Unit) {
    Text(
        "QoS ${qos.code}",
        color = Tokens.text,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
            .clickable(role = Role.DropdownList) { onChange(Qos.entries[(qos.ordinal + 1) % Qos.entries.size]) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun FileInput(label: String, path: Path, check: FileCheck?, onBrowse: () -> Path?, onChange: (Path) -> Unit) {
    Labeled(label) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(path.toString(), { v -> onChange(Path.of(v.trim())) }, Modifier.weight(1f), mono = true)
            ToolButton("Browse…", { onBrowse()?.let(onChange) })
        }
        when (check) {
            is FileCheck.Ok -> Hint(check.summary, Tokens.ok)
            is FileCheck.Problem -> Hint(check.message, Tokens.err)
            null -> {}
        }
    }
}
