package app.mqttdiscover.ui

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.SavedMessage
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfilesEditingTest {
    @TempDir
    lateinit var dir: Path

    private fun message(profileId: String) =
        SavedMessage("", profileId, "Start", "t", Payload.utf8("on"), PayloadEncoding.TEXT, Qos.AT_LEAST_ONCE, false, DraftProperties())

    @Test
    fun `deleting a profile removes its saved messages and keeps the others`() {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null)
        try {
            val a = sampleProfile(id = "a", name = "A")
            val b = sampleProfile(id = "b", name = "B")
            graph.profileStore.save(ProfilesDocument(profiles = listOf(a, b), lastActiveProfileId = "b"))
            val document = AppDocument(graph.profileStore.load())
            graph.savedMessages.save(message("a"))
            val kept = graph.savedMessages.save(message("b"))

            assertEquals("Profiles saved.", document.saveProfiles(graph, listOf(b), "b"))
            assertEquals(emptyList(), graph.savedMessages.forProfile("a"))
            assertEquals(listOf(kept.id), graph.savedMessages.forProfile("b").map { it.id })
        } finally {
            graph.shutdown()
        }
    }
}
