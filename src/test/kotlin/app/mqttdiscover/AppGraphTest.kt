package app.mqttdiscover

import app.mqttdiscover.profiles.Settings
import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.profiles.sampleProfile
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class AppGraphTest {
    @TempDir lateinit var dir: Path

    @Test
    fun `the saved settings are read when the graph is built`() {
        val file = dir.resolve("profiles.json")
        SettingsStore(file).save(Settings(profiles = listOf(sampleProfile(id = "a", name = "Before")), lastActiveProfileId = "a"))
        val graph = AppGraph(configFile = file, reportPath = null)
        try {
            // A later change to the file by someone else is not what the app works with.
            SettingsStore(file).save(Settings(profiles = listOf(sampleProfile(id = "a", name = "After")), lastActiveProfileId = "a"))
            assertEquals("Before", graph.settings.profileName("a"))
        } finally {
            graph.shutdown()
        }
    }
}
