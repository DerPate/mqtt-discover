package app.mqttdiscover.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp

/** Design tokens (mockup/layout-mockup.html, spec §14): the current theme's colors, the fonts and text sizes. */
object Tokens {
    /**
     * The app-wide theme (D48). Colors are read through it, so whatever read one while composing or drawing runs again
     * when it changes. A color copied into a `val` or a `remember` does not: read it on use, or key the `remember` on this.
     */
    var theme by mutableStateOf(Theme.DEFAULT_DARK)

    val bg: Color get() = theme.colors.bg
    val panel: Color get() = theme.colors.panel
    val hover: Color get() = theme.colors.hover
    val line: Color get() = theme.colors.line
    val border: Color get() = theme.colors.border
    val menu: Color get() = theme.colors.menu
    val text: Color get() = theme.colors.text
    val muted: Color get() = theme.colors.muted
    val faint: Color get() = theme.colors.faint
    val accent: Color get() = theme.colors.accent
    val accentSoft: Color get() = theme.colors.accentSoft
    val onAccent: Color get() = theme.colors.onAccent
    val onAccentTitle: Color get() = theme.colors.onAccentTitle
    val onAccentDetail: Color get() = theme.colors.onAccentDetail
    val ok: Color get() = theme.colors.ok
    val warn: Color get() = theme.colors.warn
    val err: Color get() = theme.colors.err
    val activity: Color get() = theme.colors.activity
    val pinnedBanner: Color get() = theme.colors.pinnedBanner
    val searchMatch: Color get() = theme.colors.searchMatch
    val diffRemovedBg: Color get() = theme.colors.diffRemovedBg
    val diffAddedBg: Color get() = theme.colors.diffAddedBg
    val link: Color get() = theme.colors.link
    val jsonKey: Color get() = theme.colors.jsonKey
    val jsonString: Color get() = theme.colors.jsonString
    val jsonNumber: Color get() = theme.colors.jsonNumber
    val jsonLiteral: Color get() = theme.colors.jsonLiteral

    val uiFont = FontFamily(
        Font("fonts/Inter-Regular.ttf", FontWeight.Normal),
        Font("fonts/Inter-Medium.ttf", FontWeight.Medium),
        Font("fonts/Inter-SemiBold.ttf", FontWeight.SemiBold),
    )
    const val MONO_REGULAR_FILE = "fonts/JetBrainsMono-Regular.ttf"
    val monoFont = FontFamily(
        Font(MONO_REGULAR_FILE, FontWeight.Normal),
        Font("fonts/JetBrainsMono-Medium.ttf", FontWeight.Medium),
    )
    val uiSize = 13.sp
    val monoSize = 12.sp
    val hintSize = 11.5.sp
}
