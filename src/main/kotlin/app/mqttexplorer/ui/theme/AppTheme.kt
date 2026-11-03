package app.mqttexplorer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle

private val colors = darkColorScheme(
    primary = Tokens.accent,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    secondaryContainer = Tokens.accentSoft,
    background = Tokens.bg,
    onBackground = Tokens.text,
    surface = Tokens.panel,
    onSurface = Tokens.text,
    surfaceVariant = Tokens.hover,
    onSurfaceVariant = Tokens.muted,
    outline = Tokens.line,
    outlineVariant = Tokens.line,
    error = Tokens.err,
)

private val base = TextStyle(fontFamily = Tokens.uiFont, fontSize = Tokens.uiSize, color = Tokens.text)

private val typography = Typography(
    bodyLarge = base,
    bodyMedium = base,
    bodySmall = base.copy(fontSize = Tokens.monoSize, color = Tokens.muted),
    labelLarge = base,
    labelMedium = base,
    labelSmall = base.copy(fontSize = Tokens.monoSize),
    titleSmall = base,
    titleMedium = base,
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
