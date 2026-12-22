package app.mqttdiscover.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle

private fun colorScheme(theme: Theme): ColorScheme {
    val c = theme.colors
    return (if (theme.light) lightColorScheme() else darkColorScheme()).copy(
        primary = c.accent,
        onPrimary = c.onAccentTitle,
        secondaryContainer = c.accentSoft,
        background = c.bg,
        onBackground = c.text,
        surface = c.panel,
        onSurface = c.text,
        surfaceVariant = c.hover,
        onSurfaceVariant = c.muted,
        surfaceContainer = c.menu,
        outline = c.line,
        outlineVariant = c.line,
        error = c.err,
    )
}

private fun typography(colors: ThemeColors): Typography {
    val base = TextStyle(fontFamily = Tokens.uiFont, fontSize = Tokens.uiSize, color = colors.text)
    return Typography(
        bodyLarge = base,
        bodyMedium = base,
        bodySmall = base.copy(fontSize = Tokens.monoSize, color = colors.muted),
        labelLarge = base,
        labelMedium = base,
        labelSmall = base.copy(fontSize = Tokens.monoSize),
        titleSmall = base,
        titleMedium = base,
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val theme = Tokens.theme
    MaterialTheme(
        colorScheme = remember(theme) { colorScheme(theme) },
        typography = remember(theme) { typography(theme.colors) },
        content = content,
    )
}
