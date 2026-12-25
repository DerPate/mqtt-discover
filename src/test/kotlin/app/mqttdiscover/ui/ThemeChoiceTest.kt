package app.mqttdiscover.ui

import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.SavedSettings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ThemeChoiceTest {
    @TempDir
    lateinit var dir: Path

    @AfterTest
    fun reset() {
        Tokens.theme = Theme.DEFAULT_DARK
    }

    @Test
    fun `a chosen theme applies at once and is there on the next start`() {
        val store = SettingsStore(dir.resolve("profiles.json"))
        SavedSettings(store).chooseTheme(Theme.FRAPPE)
        assertEquals(Theme.FRAPPE, Tokens.theme)

        val next = assertIs<ProfileLoadResult.Loaded>(store.load()).settings
        assertEquals(Theme.FRAPPE, Theme.byId(next.theme))
    }

    @Test
    fun `with a broken or newer profiles file the theme applies and the file is left alone`() {
        for (content in listOf("{ broken", """{"schemaVersion": 99}""")) {
            val store = SettingsStore(dir.resolve("profiles.json"))
            store.file.writeText(content)
            SavedSettings(store).chooseTheme(Theme.LATTE)
            assertEquals(Theme.LATTE, Tokens.theme)
            assertEquals(content, store.file.readText())
        }
    }

    @Test
    fun `a file that can't be written keeps the theme for the session`() {
        // A directory in place of the temporary file makes the write fail.
        dir.resolve("profiles.json.tmp").createDirectory()
        val store = SettingsStore(dir.resolve("profiles.json"))
        val document = SavedSettings(store)
        document.chooseTheme(Theme.MOCHA)
        assertEquals(Theme.MOCHA, Tokens.theme)
        assertEquals(Theme.MOCHA.id, document.settings.theme)
    }

    @Test
    fun `starting over after a broken profiles file keeps the theme`() {
        val store = SettingsStore(dir.resolve("profiles.json"))
        store.file.writeText("{ broken")
        val document = SavedSettings(store)
        document.chooseTheme(Theme.LATTE)
        document.startOver()
        assertEquals(Theme.LATTE.id, document.settings.theme)
        assertEquals(ProfileLoadResult.NotFound, document.loadResult)
    }
}
