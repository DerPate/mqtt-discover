package app.mqttdiscover.ui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mqttdiscover.ui.about.Link
import app.mqttdiscover.ui.theme.Tokens

/** First start, while no profile is saved (D45, spec §14, mockup `#first-start`). */
@Composable
internal fun WelcomeCard(onCreateProfile: () -> Unit, onTakeTour: () -> Unit, onImport: () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 600.dp)) {
            Text(
                "Welcome to MQTT Discover",
                color = Tokens.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Tokens.uiFont,
            )
            Text(
                "Browse the topics on a HiveMQ broker, inspect and compare payloads, and publish test messages. " +
                    "Start with a profile for your broker, or look around first.",
                color = Tokens.muted,
                fontSize = Tokens.uiSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
            )
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Choice(
                    "Create a profile",
                    "Broker address, protocol and security. CA and client certificates are checked as you pick them.",
                    primary = true,
                    onClick = onCreateProfile,
                    modifier = Modifier.weight(1f),
                )
                Choice(
                    "Take the tour",
                    "Seven stops through the main window, on sample data. Nothing connects to a broker.",
                    primary = false,
                    onClick = onTakeTour,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Small("Have a profiles file from a colleague? ")
                Link("Import profiles…", onImport)
                Small(" · The tour stays available in About (ⓘ).")
            }
        }
    }
}

@Composable
private fun Choice(title: String, text: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier
            .fillMaxHeight()
            .background(if (primary) Tokens.accent else Tokens.panel, shape)
            .border(1.dp, if (primary) Tokens.accent else Tokens.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            title,
            color = if (primary) Color.White else Tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = Tokens.uiFont,
        )
        Text(
            text,
            color = if (primary) PRIMARY_DETAIL else Tokens.muted,
            fontSize = Tokens.hintSize,
            lineHeight = 17.sp,
            fontFamily = Tokens.uiFont,
        )
    }
}

@Composable
private fun Small(text: String) {
    Text(text, color = Tokens.faint, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
}

// The mockup's light blue for the description on the accent background.
private val PRIMARY_DETAIL = Color(0xFFDCE6FD)
