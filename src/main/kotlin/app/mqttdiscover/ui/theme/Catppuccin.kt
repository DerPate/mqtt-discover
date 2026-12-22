package app.mqttdiscover.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** The colors a flavour uses here, by their names in the official palette (github.com/catppuccin/palette 1.8.0). */
private class Flavour(
    val base: Color,
    val mantle: Color,
    val surface0: Color,
    val surface1: Color,
    val surface2: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val blue: Color,
    val green: Color,
    val yellow: Color,
    val peach: Color,
    val red: Color,
    val mauve: Color,
) {
    fun colors(warn: Color = yellow) = ThemeColors(
        bg = base,
        panel = mantle,
        hover = surface0,
        line = surface1,
        border = surface2,
        menu = mantle,
        text = text,
        muted = muted,
        faint = faint,
        accent = blue,
        accentSoft = blue.copy(alpha = 0.25f).compositeOver(base),
        onAccent = base,
        onAccentTitle = base,
        onAccentDetail = base,
        ok = green,
        warn = warn,
        err = red,
        activity = yellow,
        pinnedBanner = yellow.copy(alpha = 0.15f).compositeOver(base),
        // The strongest tint that keeps text on it at 4.5:1 in every flavour.
        searchMatch = yellow.copy(alpha = 0.25f),
        diffRemovedBg = red.copy(alpha = 0.14f),
        diffAddedBg = green.copy(alpha = 0.14f),
        link = blue,
        jsonKey = blue,
        jsonString = green,
        jsonNumber = peach,
        jsonLiteral = mauve,
    )
}

internal val latte = Flavour(
    base = Color(0xFFEFF1F5),
    mantle = Color(0xFFE6E9EF),
    surface0 = Color(0xFFCCD0DA),
    surface1 = Color(0xFFBCC0CC),
    surface2 = Color(0xFFACB0BE),
    text = Color(0xFF4C4F69),
    // Subtext 1 and overlay 2, one step darker than in the dark flavours, so they read on the light background.
    muted = Color(0xFF5C5F77),
    faint = Color(0xFF7C7F93),
    blue = Color(0xFF1E66F5),
    green = Color(0xFF40A02B),
    yellow = Color(0xFFDF8E1D),
    peach = Color(0xFFFE640B),
    red = Color(0xFFD20F39),
    mauve = Color(0xFF8839EF),
    // Not in the palette: its yellow has a contrast of only 2.3:1 as text on the light background.
).colors(warn = Color(0xFF8F5400))

internal val frappe = Flavour(
    base = Color(0xFF303446),
    mantle = Color(0xFF292C3C),
    surface0 = Color(0xFF414559),
    surface1 = Color(0xFF51576D),
    surface2 = Color(0xFF626880),
    text = Color(0xFFC6D0F5),
    muted = Color(0xFFA5ADCE),
    faint = Color(0xFF838BA7),
    blue = Color(0xFF8CAAEE),
    green = Color(0xFFA6D189),
    yellow = Color(0xFFE5C890),
    peach = Color(0xFFEF9F76),
    red = Color(0xFFE78284),
    mauve = Color(0xFFCA9EE6),
).colors()

internal val macchiato = Flavour(
    base = Color(0xFF24273A),
    mantle = Color(0xFF1E2030),
    surface0 = Color(0xFF363A4F),
    surface1 = Color(0xFF494D64),
    surface2 = Color(0xFF5B6078),
    text = Color(0xFFCAD3F5),
    muted = Color(0xFFA5ADCB),
    faint = Color(0xFF8087A2),
    blue = Color(0xFF8AADF4),
    green = Color(0xFFA6DA95),
    yellow = Color(0xFFEED49F),
    peach = Color(0xFFF5A97F),
    red = Color(0xFFED8796),
    mauve = Color(0xFFC6A0F6),
).colors()

internal val mocha = Flavour(
    base = Color(0xFF1E1E2E),
    mantle = Color(0xFF181825),
    surface0 = Color(0xFF313244),
    surface1 = Color(0xFF45475A),
    surface2 = Color(0xFF585B70),
    text = Color(0xFFCDD6F4),
    muted = Color(0xFFA6ADC8),
    faint = Color(0xFF7F849C),
    blue = Color(0xFF89B4FA),
    green = Color(0xFFA6E3A1),
    yellow = Color(0xFFF9E2AF),
    peach = Color(0xFFFAB387),
    red = Color(0xFFF38BA8),
    mauve = Color(0xFFCBA6F7),
).colors()
