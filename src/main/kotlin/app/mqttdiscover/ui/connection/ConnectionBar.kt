package app.mqttdiscover.ui.connection

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.encrypted
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.liveConnectionOf
import app.mqttdiscover.ui.theme.Tokens

@Composable
fun ConnectionBar(
    profiles: List<EnvironmentProfile>,
    active: EnvironmentProfile?,
    state: ConnectionState,
    onSelectProfile: (EnvironmentProfile) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onEditProfiles: () -> Unit,
    onAbout: (() -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < TOP_BAR_COMPACT_BELOW
        val barWidth = maxWidth
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The window title still names the app.
            if (!compact) {
                Text(
                    "MQTT Discover",
                    color = Tokens.text,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = Tokens.uiSize,
                    fontFamily = Tokens.uiFont,
                )
            }
            ProfilePicker(profiles, active, onSelectProfile)
            if (active != null) Endpoint(shownProfile(active, state), compact)
            val (dot, label) = stateLabel(state)
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            val stateWidth = if (compact && active != null) {
                Modifier.widthIn(max = barWidth * STATE_SHARE)
            } else {
                Modifier.weight(1f)
            }
            Tooltip(label, stateWidth) {
                Text(
                    label,
                    color = if (state is ConnectionState.Error) Tokens.err else Tokens.text,
                    fontSize = Tokens.uiSize,
                    fontFamily = Tokens.uiFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val idle = state is ConnectionState.Disconnected || state is ConnectionState.Error
            ToolButton(
                if (idle) "Connect" else "Disconnect",
                { if (idle) onConnect() else onDisconnect() },
                primary = idle,
                enabled = active != null && state !is ConnectionState.Disconnecting,
            )
            ToolButton("Edit profiles…", onEditProfiles)
            onAbout?.let { InfoButton(it) }
        }
    }
}

/** While connected, the established connection; saved edits apply at the next connect (R5). */
private fun shownProfile(active: EnvironmentProfile, state: ConnectionState): EnvironmentProfile = liveConnectionOf(active, state)?.let {
    active.copy(
        host = it.host,
        port = it.port,
        version = it.version,
        transport = it.transport,
        security = it.security,
        trust = it.trust,
        identity = it.identity,
    )
} ?: active

/** Address, protocol and security chips; compact, the address gives way first and the chip shows only its mode (D44). */
@Composable
private fun RowScope.Endpoint(shown: EnvironmentProfile, compact: Boolean) {
    val address = addressLabel(shown)
    if (compact) {
        Tooltip(address, Modifier.weight(1f)) {
            Text(
                address,
                color = Tokens.muted,
                fontSize = Tokens.monoSize,
                fontFamily = Tokens.monoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Text(address, color = Tokens.muted, fontSize = Tokens.monoSize, fontFamily = Tokens.monoFont)
    }
    Chip(if (shown.version == MqttVersion.V5) "MQTT 5" else "MQTT 3.1.1")
    if (compact) Tooltip(securityLabel(shown)) { Chip(securityShortLabel(shown)) } else Chip(securityLabel(shown))
}

/** Below this bar width the brand goes, the address may end in an ellipsis and the security chip shows only its mode (D44). */
internal val TOP_BAR_COMPACT_BELOW = 1440.dp

/** Most of a compact bar the state label may take; a longer one (an error) ends in "…" with the full text on hover. */
private const val STATE_SHARE = 0.4f

@Composable
private fun InfoButton(onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Box(
        Modifier.size(24.dp)
            .background(if (hovered) Tokens.hover else Color.Transparent, CircleShape)
            .border(1.dp, Tokens.line, CircleShape)
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "About MQTT Discover" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "i",
            color = if (hovered) Tokens.text else Tokens.muted,
            fontSize = Tokens.uiSize,
            fontWeight = FontWeight.SemiBold,
            fontFamily = Tokens.uiFont,
        )
    }
}

fun identityLabel(id: IdentityReference): String = when (id) {
    is IdentityReference.Pkcs12 -> "mTLS · ${id.bundle.fileName}" + (id.alias?.let { " (alias $it)" } ?: "")
    is IdentityReference.PemFiles -> "mTLS · ${id.certificateChain.fileName} + ${id.privateKey.fileName}"
}

private const val MS_PER_SECOND = 1_000L

fun securityShortLabel(p: EnvironmentProfile): String = when (p.security) {
    SecurityMode.NONE -> "No TLS"
    SecurityMode.TLS -> "TLS"
    SecurityMode.MTLS -> "mTLS"
}

fun securityLabel(p: EnvironmentProfile): String = when (p.security) {
    SecurityMode.NONE -> "No TLS"

    SecurityMode.TLS -> when (val trust = p.trust) {
        is TrustConfig.CaFile -> "TLS · ${trust.path.fileName}"
        TrustConfig.SystemStore, null -> "TLS · system trust"
    }

    SecurityMode.MTLS -> p.identity?.let(::identityLabel) ?: "mTLS"
}

fun addressLabel(p: EnvironmentProfile): String = when (val t = p.transport) {
    Transport.Tcp -> "${p.host}:${p.port}"
    is Transport.WebSocket -> "${if (p.encrypted) "wss" else "ws"}://${p.host}:${p.port}${t.path}"
}

fun stateLabel(state: ConnectionState): Pair<Color, String> = when (state) {
    ConnectionState.Disconnected -> Tokens.faint to "Disconnected"

    is ConnectionState.SecretRequired -> Tokens.warn to "Waiting for password"

    is ConnectionState.Connecting -> Tokens.warn to "Connecting"

    // Read from the live connection: an edited, not yet reconnected profile must not change this.
    is ConnectionState.Connected -> {
        val label = if (state.unencryptedRemote) "Connected (unencrypted)" else "Connected"
        val negotiated = state.live?.negotiatedSummary().orEmpty()
        (if (state.unencryptedRemote) Tokens.warn else Tokens.ok) to (listOf(label) + negotiated).joinToString(" · ")
    }

    is ConnectionState.Reconnecting ->
        Tokens.warn to
            "Reconnecting (attempt ${state.attempt}, next in ${Math.ceilDiv(state.nextAttemptInMs, MS_PER_SECOND)} s)"

    ConnectionState.Disconnecting -> Tokens.warn to "Disconnecting"

    is ConnectionState.Error -> Tokens.err to state.error.message
}

@Composable
private fun Chip(text: String) {
    Text(
        text,
        color = Tokens.muted,
        fontSize = Tokens.hintSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ProfilePicker(profiles: List<EnvironmentProfile>, active: EnvironmentProfile?, onSelect: (EnvironmentProfile) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            (active?.name ?: "No profile") + " ▾",
            color = Tokens.text,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.border(1.dp, Tokens.line, RoundedCornerShape(4.dp))
                .clickable(role = Role.DropdownList) { open = true }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        DropdownMenu(open, { open = false }) {
            profiles.forEach { p ->
                DropdownMenuItem(text = { Text(p.name, fontFamily = Tokens.uiFont) }, onClick = {
                    open = false
                    onSelect(p)
                })
            }
        }
    }
}
