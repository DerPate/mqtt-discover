package app.mqttdiscover.ui.theme

import androidx.compose.ui.graphics.Color

/** Every color a theme sets (D48); `Tokens` hands them to the UI. */
class ThemeColors(
    val bg: Color,
    val panel: Color,
    val hover: Color,
    val line: Color,
    /** Stronger than [line], for floating cards. */
    val border: Color,
    /** Background of Material dropdown menus. */
    val menu: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val accentSoft: Color,
    /** Text of a primary button. */
    val onAccent: Color,
    val onAccentTitle: Color,
    val onAccentDetail: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val activity: Color,
    val pinnedBanner: Color,
    val searchMatch: Color,
    val diffRemovedBg: Color,
    val diffAddedBg: Color,
    val link: Color,
    val jsonKey: Color,
    val jsonString: Color,
    val jsonNumber: Color,
    val jsonLiteral: Color,
)

/** The themes of the Settings menu, in menu order (D48). [id] is stored in the profiles document: never change one. */
enum class Theme(val id: String, val label: String, val colors: ThemeColors, val light: Boolean = false) {
    DEFAULT_DARK("default-dark", "Default dark", defaultDark),
    LATTE("catppuccin-latte", "Catppuccin Latte", latte, light = true),
    FRAPPE("catppuccin-frappe", "Catppuccin Frappé", frappe),
    MACCHIATO("catppuccin-macchiato", "Catppuccin Macchiato", macchiato),
    MOCHA("catppuccin-mocha", "Catppuccin Mocha", mocha),
    ;

    companion object {
        /** A missing id, or one from a newer version, is the default theme. */
        fun byId(id: String?): Theme = entries.firstOrNull { it.id == id } ?: DEFAULT_DARK
    }
}

/** The colors of the agreed mockup (mockup/layout-mockup.html, spec §14). */
private val defaultDark = ThemeColors(
    bg = Color(0xFF1E1F22),
    panel = Color(0xFF2B2D30),
    hover = Color(0xFF2E3034),
    line = Color(0xFF393B40),
    border = Color(0xFF4E5157),
    menu = Color(0xFF211F26),
    text = Color(0xFFDFE1E5),
    muted = Color(0xFF9DA0A8),
    faint = Color(0xFF6F737A),
    accent = Color(0xFF3574F0),
    accentSoft = Color(0xFF2E436E),
    onAccent = Color(0xFFDFE1E5),
    onAccentTitle = Color.White,
    onAccentDetail = Color(0xFFDCE6FD),
    ok = Color(0xFF5FB865),
    warn = Color(0xFFE5A84B),
    err = Color(0xFFF75464),
    activity = Color(0xFFE0B45A),
    pinnedBanner = Color(0xFF3A3427),
    searchMatch = Color(0xFFE5A84B).copy(alpha = 0.35f),
    diffRemovedBg = Color(0x24F75464),
    diffAddedBg = Color(0x245FB865),
    link = Color(0xFF548AF7),
    jsonKey = Color(0xFFC77DBB),
    jsonString = Color(0xFF6AAB73),
    jsonNumber = Color(0xFF2AACB8),
    jsonLiteral = Color(0xFFCF8E6D),
)
