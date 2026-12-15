package app.mqttdiscover.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import java.nio.file.Path

/** Main libraries and fonts; the full list is in the licenses window. */
private val MAIN_LICENSES = listOf(
    "Compose Multiplatform, Skiko" to "Apache-2.0",
    "Kotlin, kotlinx.coroutines" to "Apache-2.0",
    "HiveMQ MQTT Client" to "Apache-2.0",
    "Bouncy Castle" to "MIT",
    "Jackson" to "Apache-2.0",
    "OSHI" to "MIT",
    "JBoss Logging, JBoss LogManager" to "Apache-2.0",
    "Inter, JetBrains Mono fonts" to "OFL-1.1",
)

@Composable
fun AboutDialogContent(
    info: AboutInfo,
    note: String?,
    onCopy: () -> Unit,
    onOpenFolder: (Path) -> Unit,
    onShowLicenses: () -> Unit,
    onClose: () -> Unit,
    /** Starts the feature tour (D45); without it the link is not shown. */
    onTakeTour: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize().background(Tokens.panel)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text("MQTT Discover", color = Tokens.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = Tokens.uiFont)
                Text(
                    "Desktop client for HiveMQ brokers",
                    color = Tokens.muted,
                    fontSize = Tokens.uiSize,
                    fontFamily = Tokens.uiFont,
                )
                onTakeTour?.let { Box(Modifier.padding(top = 6.dp)) { Link("Take the tour", it) } }
            }
            Group("Build") {
                Field("Version", info.version)
                Field("Commit", "${info.shortCommit} · ${info.commitDate}")
            }
            Group("Runtime") {
                Field("Java", info.java)
                Field("Operating system", info.os)
                Field("HiveMQ MQTT Client", info.hivemqClient)
            }
            Group("Folders") {
                Field("Configuration", info.configDirectory.toString()) { Link("Open folder") { onOpenFolder(info.configDirectory) } }
                Field("Logs", info.logDirectory.toString()) { Link("Open folder") { onOpenFolder(info.logDirectory) } }
            }
            Group("Third-party software") {
                MAIN_LICENSES.forEach { (name, license) ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            name,
                            color = Tokens.text,
                            fontSize = Tokens.uiSize,
                            fontFamily = Tokens.uiFont,
                            modifier = Modifier.weight(1f),
                        )
                        Text(license, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.monoFont)
                    }
                }
                Spacer(Modifier.padding(top = 2.dp))
                Link("All third-party licenses…", onShowLicenses)
            }
        }
        HorizontalDivider(color = Tokens.line)
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f)) {
                if (note !=
                    null
                ) {
                    Hint(note, Tokens.text)
                } else {
                    Hint("Copy adds version, commit, runtime and folders as text for bug reports. No profiles, passwords or keys.")
                }
            }
            ToolButton("Copy", onCopy)
            ToolButton("Close", onClose, primary = true)
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = Tokens.muted, fontSize = Tokens.hintSize, fontWeight = FontWeight.SemiBold, fontFamily = Tokens.uiFont)
        content()
    }
}

@Composable
private fun Field(label: String, value: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, color = Tokens.muted, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont, modifier = Modifier.width(150.dp))
        Text(value, color = Tokens.text, fontSize = Tokens.monoSize, fontFamily = Tokens.monoFont, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Tokens.link,
        fontSize = Tokens.uiSize,
        fontFamily = Tokens.uiFont,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 2.dp),
    )
}
