package app.mqttdiscover.ui.tree

import app.mqttdiscover.profiles.SavedSettings
import app.mqttdiscover.profiles.Settings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.profiles.sampleProfile
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TreeColumnsStateTest {
    @TempDir lateinit var dir: Path

    private val document by lazy {
        val store = SettingsStore(dir.resolve("profiles.json"))
        store.save(
            Settings(
                profiles = listOf(sampleProfile(id = "a"), sampleProfile(id = "b")),
                lastActiveProfileId = "a",
                treeLayouts = mapOf("b" to TreeLayout(setOf(TreeColumn.LAST), 140)),
            ),
        )
        SavedSettings(store)
    }

    @Test
    fun `without a saved layout a workspace starts fresh and changes stay in the session`() {
        val state = TreeColumnsState()
        state.seed(document.savedTreeLayout("a"))
        assertEquals(TreeLayout(), state.layout)
        assertFalse(state.keep)
        state.change(TreeLayout(topicWidthDp = 120)) { document.keepTreeLayout("a", it) }
        assertEquals(TreeLayout(topicWidthDp = 120), state.layout)
        assertEquals(null, document.savedTreeLayout("a"))
    }

    @Test
    fun `keeping stores the layout under the profile and follows later changes`() {
        val state = TreeColumnsState()
        state.seed(null)
        state.change(TreeLayout(topicWidthDp = 120)) { document.keepTreeLayout("a", it) }
        state.setKeep(true) { document.keepTreeLayout("a", it) }
        assertEquals(TreeLayout(topicWidthDp = 120), document.savedTreeLayout("a"))
        state.change(TreeLayout(setOf(TreeColumn.PREVIEW), 120)) { document.keepTreeLayout("a", it) }
        assertEquals(TreeLayout(setOf(TreeColumn.PREVIEW), 120), document.savedTreeLayout("a"))
        assertEquals(TreeLayout(setOf(TreeColumn.LAST), 140), document.savedTreeLayout("b"))
    }

    @Test
    fun `a saved layout seeds a new workspace with keep ticked, once`() {
        val state = TreeColumnsState()
        state.seed(document.savedTreeLayout("b"))
        assertEquals(TreeLayout(setOf(TreeColumn.LAST), 140), state.layout)
        assertTrue(state.keep)
        state.change(TreeLayout()) { document.keepTreeLayout("b", it) }
        state.seed(TreeLayout(setOf(TreeColumn.LAST), 140))
        assertEquals(TreeLayout(), state.layout)
    }

    @Test
    fun `unticking keep removes the saved layout and leaves other profiles`() {
        document.keepTreeLayout("a", TreeLayout(topicWidthDp = 150))
        val state = TreeColumnsState()
        state.seed(document.savedTreeLayout("b"))
        state.setKeep(false) { document.keepTreeLayout("b", it) }
        assertEquals(null, document.savedTreeLayout("b"))
        assertEquals(mapOf("a" to TreeLayout(topicWidthDp = 150)), document.settings.treeLayouts)
        document.keepTreeLayout("a", null)
        assertEquals(null, document.settings.treeLayouts)
    }
}
