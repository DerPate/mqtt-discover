package app.mqttdiscover.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThemeTest {
    @AfterTest
    fun reset() {
        Tokens.theme = Theme.DEFAULT_DARK
    }

    @Test
    fun `Default dark is the theme at first and keeps the colors from before themes`() {
        assertEquals(Theme.DEFAULT_DARK, Tokens.theme)
        val expected = mapOf(
            0xFF1E1F22 to Tokens.bg, 0xFF2B2D30 to Tokens.panel, 0xFF2E3034 to Tokens.hover, 0xFF393B40 to Tokens.line,
            0xFFDFE1E5 to Tokens.text, 0xFF9DA0A8 to Tokens.muted, 0xFF6F737A to Tokens.faint, 0xFF3574F0 to Tokens.accent,
            0xFF2E436E to Tokens.accentSoft, 0xFF5FB865 to Tokens.ok, 0xFFE5A84B to Tokens.warn, 0xFFF75464 to Tokens.err,
            0xFFE0B45A to Tokens.activity, 0xFF3A3427 to Tokens.pinnedBanner, 0x24F75464L to Tokens.diffRemovedBg,
            0x245FB865L to Tokens.diffAddedBg, 0xFF548AF7 to Tokens.link, 0xFFC77DBB to Tokens.jsonKey,
            0xFF6AAB73 to Tokens.jsonString, 0xFF2AACB8 to Tokens.jsonNumber, 0xFFCF8E6D to Tokens.jsonLiteral,
            0xFF4E5157 to Tokens.border, 0xFFFFFFFF to Tokens.onAccentTitle, 0xFFDCE6FD to Tokens.onAccentDetail,
        )
        for ((argb, actual) in expected) assertEquals(Color(argb), actual)
        assertEquals(Tokens.text, Tokens.onAccent)
        assertEquals(Tokens.warn.copy(alpha = 0.35f), Tokens.searchMatch)
        assertEquals(darkColorScheme().surfaceContainer, Tokens.menu)
    }

    @Test
    fun `tokens follow the theme`() {
        Tokens.theme = Theme.LATTE
        assertEquals(Color(0xFFEFF1F5), Tokens.bg)
        assertEquals(Color(0xFF1E66F5), Tokens.accent)
        Tokens.theme = Theme.MOCHA
        assertEquals(Color(0xFF1E1E2E), Tokens.bg)
        assertEquals(Color(0xFFFAB387), Tokens.jsonNumber)
    }

    @Test
    fun `text and warnings are readable in every theme`() {
        for (theme in Theme.entries) {
            val c = theme.colors
            val pairs = listOf(
                "text on bg" to (c.text to c.bg),
                "text on panel" to (c.text to c.panel),
                "text on selection" to (c.text to c.accentSoft),
                "text on banner" to (c.text to c.pinnedBanner),
                "warning on bg" to (c.warn to c.bg),
                "warning on panel" to (c.warn to c.panel),
                "warning on banner" to (c.warn to c.pinnedBanner),
                "match" to (c.text to c.searchMatch.compositeOver(c.bg)),
            )
            for ((what, pair) in pairs) {
                val ratio = contrast(pair.first, pair.second)
                assertTrue(ratio >= READABLE, "$theme $what: $ratio")
            }
        }
    }

    @Test
    fun `ids are unique and an unknown or missing id is Default dark`() {
        assertEquals(Theme.entries.size, Theme.entries.map { it.id }.toSet().size)
        for (theme in Theme.entries) assertEquals(theme, Theme.byId(theme.id))
        assertEquals(Theme.DEFAULT_DARK, Theme.byId("nope"))
        assertEquals(Theme.DEFAULT_DARK, Theme.byId(null))
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private companion object {
        const val READABLE = 4.5f
    }
}
