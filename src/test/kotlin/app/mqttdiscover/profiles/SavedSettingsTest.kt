package app.mqttdiscover.profiles

import app.mqttdiscover.tour.TourSample
import app.mqttdiscover.workspace.WorkspaceDescriptor
import app.mqttdiscover.workspace.WorkspaceId
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedSettingsTest {
    @TempDir lateinit var dir: Path

    private fun store() = SettingsStore(dir.resolve("profiles.json"))

    private fun loaded(store: SettingsStore): Settings = assertIs<ProfileLoadResult.Loaded>(store.load()).settings

    private val window = WindowSettings(1400, 800, 0.5f)
    private val broken = listOf("{ broken", """{"schemaVersion": 99}""")

    @Test
    fun `a theme is written at once when the file is writable`() {
        val store = store()
        SavedSettings(store).setTheme("catppuccin-frappe")
        assertEquals("catppuccin-frappe", loaded(store).theme)
    }

    @Test
    fun `theme, window and tabs never write over a broken or newer file`() {
        for (content in broken) {
            val store = store()
            store.file.writeText(content)
            val settings = SavedSettings(store)
            settings.setTheme("catppuccin-latte")
            settings.rememberTabs(listOf(WorkspaceDescriptor(WorkspaceId("w"), "a")), WorkspaceId("w"), "a")
            settings.saveOnClose(window)
            assertEquals(content, store.file.readText())
            assertEquals("catppuccin-latte", settings.settings.theme, "the theme still lasts for the session")
        }
    }

    @Test
    fun `saving profiles over a broken file quarantines it first`() {
        val store = store()
        store.file.writeText("{ broken")
        val settings = SavedSettings(store)
        assertEquals(ProfilesSave.Saved, settings.saveProfiles(listOf(sampleProfile()), null))
        assertTrue(dir.listDirectoryEntries().any { it.name.startsWith("profiles.json.broken-") })
        assertEquals(listOf(sampleProfile()), loaded(store).profiles)
        assertTrue(settings.writable)
    }

    @Test
    fun `saving profiles over a newer file is refused`() {
        val store = store()
        val newer = """{"schemaVersion": 99}"""
        store.file.writeText(newer)
        assertEquals(ProfilesSave.Refused, SavedSettings(store).saveProfiles(listOf(sampleProfile()), null))
        assertEquals(newer, store.file.readText())
    }

    @Test
    fun `saving profiles picks the active profile and drops tree layouts of removed profiles`() {
        val store = store()
        val a = sampleProfile(id = "a", name = "A")
        val b = sampleProfile(id = "b", name = "B")
        val layouts = mapOf("a" to TreeLayout(topicWidthDp = 150), "b" to TreeLayout(setOf(TreeColumn.LAST)))
        store.save(Settings(profiles = listOf(a, b), lastActiveProfileId = "a", treeLayouts = layouts))
        val settings = SavedSettings(store)

        settings.saveProfiles(listOf(b), "a")
        assertEquals(mapOf("b" to TreeLayout(setOf(TreeColumn.LAST))), settings.settings.treeLayouts)
        assertEquals("b", settings.settings.lastActiveProfileId)
        settings.saveProfiles(emptyList(), null)
        assertNull(settings.settings.treeLayouts)
    }

    @Test
    fun `tabs and tree layouts are written with the window on close`() {
        val store = store()
        val settings = SavedSettings(store)
        val tab = WorkspaceDescriptor(WorkspaceId("w"), "a")
        settings.rememberTabs(listOf(tab), tab.id, "a")
        settings.keepTreeLayout("a", TreeLayout(topicWidthDp = 180))
        assertTrue(!store.file.exists(), "tabs and layouts stay in memory until the window closes")

        settings.saveOnClose(window)
        val written = loaded(store)
        assertEquals(listOf(tab), written.workspaces)
        assertEquals(tab.id, written.selectedWorkspaceId)
        assertEquals("a", written.lastActiveProfileId)
        assertEquals(TreeLayout(topicWidthDp = 180), written.treeLayouts?.get("a"))
        assertEquals(window, written.window)
        assertEquals(TreeLayout(topicWidthDp = 180), settings.savedTreeLayout("a"))
    }

    @Test
    fun `the tour workspace is never remembered`() {
        val settings = SavedSettings(store())
        val real = WorkspaceDescriptor(WorkspaceId("w"), "a")
        val tour = WorkspaceDescriptor(WorkspaceId("t"), TourSample.PROFILE_ID)
        settings.rememberTabs(listOf(real), real.id, "a")
        settings.rememberTabs(listOf(real, tour), tour.id, TourSample.PROFILE_ID)
        assertEquals(listOf(real), settings.settings.workspaces)
        assertEquals("a", settings.settings.lastActiveProfileId)
    }

    @Test
    fun `start over keeps the theme and leaves empty settings`() {
        val store = store()
        store.file.writeText("{ broken")
        val settings = SavedSettings(store)
        settings.setTheme("catppuccin-latte")
        settings.startOver()
        assertEquals(ProfileLoadResult.NotFound, settings.loadResult)
        assertEquals(Settings(profiles = emptyList(), lastActiveProfileId = null, theme = "catppuccin-latte"), settings.settings)
        assertTrue(!store.file.exists())
    }

    @Test
    fun `profile names follow the saved settings`() {
        val store = store()
        store.save(Settings(profiles = listOf(sampleProfile(id = "a", name = "A")), lastActiveProfileId = "a"))
        val settings = SavedSettings(store)
        assertEquals("A", settings.profileName("a"))
        settings.saveProfiles(listOf(sampleProfile(id = "a", name = "A2")), "a")
        assertEquals("A2", settings.profileName("a"))
        settings.saveProfiles(emptyList(), null)
        assertNull(settings.profileName("a"))
    }

    @Test
    fun `a failing write is reported, not thrown`() {
        val store = store()
        dir.resolve("profiles.json.tmp").createDirectory()
        val settings = SavedSettings(store)
        assertIs<ProfilesSave.Failed>(settings.saveProfiles(listOf(sampleProfile()), null))
        settings.saveOnClose(window)
        settings.setTheme("catppuccin-mocha")
        assertEquals("catppuccin-mocha", settings.settings.theme)
    }
}
