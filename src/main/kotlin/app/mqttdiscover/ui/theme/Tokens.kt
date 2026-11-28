package app.mqttdiscover.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp

/** Design tokens from the agreed mockup (mockup/layout-mockup.html, spec §14). */
object Tokens {
    val bg = Color(0xFF1E1F22)
    val panel = Color(0xFF2B2D30)
    val hover = Color(0xFF2E3034)
    val line = Color(0xFF393B40)
    val text = Color(0xFFDFE1E5)
    val muted = Color(0xFF9DA0A8)
    val faint = Color(0xFF6F737A)
    val accent = Color(0xFF3574F0)
    val accentSoft = Color(0xFF2E436E)
    val ok = Color(0xFF5FB865)
    val warn = Color(0xFFE5A84B)
    val err = Color(0xFFF75464)
    val activity = Color(0xFFE0B45A)
    val pinnedBanner = Color(0xFF3A3427)
    val diffRemovedBg = Color(0x24F75464)
    val diffAddedBg = Color(0x245FB865)
    val link = Color(0xFF548AF7)
    val jsonKey = Color(0xFFC77DBB)
    val jsonString = Color(0xFF6AAB73)
    val jsonNumber = Color(0xFF2AACB8)
    val jsonLiteral = Color(0xFFCF8E6D)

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
