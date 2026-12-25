package app.mqttdiscover.ui

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.ProfileLoadResult
import app.mqttdiscover.profiles.Settings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.SavedMessage
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProfilesEditingTest {
    @TempDir
    lateinit var dir: Path

    private fun message(profileId: String) =
        SavedMessage("", profileId, "Start", "t", Payload.utf8("on"), PayloadEncoding.TEXT, Qos.AT_LEAST_ONCE, false, DraftProperties())

    @Test
    fun `deleting a profile removes its saved messages and keeps the others`() {
        val a = sampleProfile(id = "a", name = "A")
        val b = sampleProfile(id = "b", name = "B")
        SettingsStore(dir.resolve("profiles.json")).save(Settings(profiles = listOf(a, b), lastActiveProfileId = "b"))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val document = graph.settings
            graph.savedMessages.save(message("a"))
            val kept = graph.savedMessages.save(message("b"))

            assertEquals("Profiles saved.", document.saveAndApplyProfiles(graph, listOf(b), "b"))
            assertEquals(emptyList(), graph.savedMessages.forProfile("a"))
            assertEquals(listOf(kept.id), graph.savedMessages.forProfile("b").map { it.id })
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `deleting a profile drops its saved tree layout`() {
        val a = sampleProfile(id = "a", name = "A")
        val b = sampleProfile(id = "b", name = "B")
        val layouts = mapOf("a" to TreeLayout(topicWidthDp = 150), "b" to TreeLayout(setOf(TreeColumn.LAST)))
        SettingsStore(
            dir.resolve("profiles.json"),
        ).save(Settings(profiles = listOf(a, b), lastActiveProfileId = "b", treeLayouts = layouts))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val document = graph.settings

            document.saveAndApplyProfiles(graph, listOf(b), "b")
            assertEquals(mapOf("b" to TreeLayout(setOf(TreeColumn.LAST))), document.settings.treeLayouts)
            document.saveAndApplyProfiles(graph, emptyList(), null)
            assertEquals(null, document.settings.treeLayouts)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `a saved-messages write failure keeps the saved profiles and is reported`() {
        val a = sampleProfile(id = "a", name = "A")
        val b = sampleProfile(id = "b", name = "B")
        SettingsStore(dir.resolve("profiles.json")).save(Settings(profiles = listOf(a, b), lastActiveProfileId = "b"))
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val document = graph.settings
            graph.savedMessages.save(message("a"))
            // A non-empty directory where the temporary file goes makes the library write fail.
            val tmp = graph.savedMessages.file.resolveSibling("${graph.savedMessages.file.fileName}.tmp")
            Files.createDirectories(tmp.resolve("blocker"))

            val notice = document.saveAndApplyProfiles(graph, listOf(b), "b")
            assertTrue(notice!!.startsWith("Profiles saved. Saved messages of removed profiles could not be deleted"), notice)
            assertEquals(
                listOf("b"),
                SettingsStore(dir.resolve("profiles.json")).load().let {
                    (it as ProfileLoadResult.Loaded).settings.profiles.map { p -> p.id }
                },
            )
        } finally {
            graph.shutdown()
        }
    }
}
