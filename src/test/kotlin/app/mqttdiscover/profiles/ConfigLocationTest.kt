package app.mqttdiscover.profiles

import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfigLocationTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `config location per OS`() {
        assertEquals(
            Path("/x/mqtt-discover/profiles.json"),
            ConfigLocation.profilesFile("Linux", mapOf("XDG_CONFIG_HOME" to "/x"), Path("/h")),
        )
        assertEquals(Path("/h/.config/mqtt-discover/profiles.json"), ConfigLocation.profilesFile("Linux", emptyMap(), Path("/h")))
        assertEquals(
            Path("C:/A/mqtt-discover/profiles.json"),
            ConfigLocation.profilesFile("Windows 11", mapOf("APPDATA" to "C:/A"), Path("/h")),
        )
    }

    @Test
    fun `the update check time is kept in the config directory`() {
        assertEquals(
            Path("/x/mqtt-discover/update-check.txt"),
            ConfigLocation.updateCheckFile(ConfigLocation.profilesFile("Linux", mapOf("XDG_CONFIG_HOME" to "/x"), Path("/h"))),
        )
        assertEquals(
            Path("C:/A/mqtt-discover/update-check.txt"),
            ConfigLocation.updateCheckFile(ConfigLocation.profilesFile("Windows 11", mapOf("APPDATA" to "C:/A"), Path("/h"))),
        )
    }

    @Test
    fun `profiles of the app's former name mqtt-explorer are looked for in the same places`() {
        assertEquals(
            Path("/x/mqtt-explorer/profiles.json"),
            ConfigLocation.legacyProfilesFile("Linux", mapOf("XDG_CONFIG_HOME" to "/x"), Path("/h")),
        )
        assertEquals(Path("/h/.config/mqtt-explorer/profiles.json"), ConfigLocation.legacyProfilesFile("Linux", emptyMap(), Path("/h")))
        assertEquals(
            Path("C:/A/mqtt-explorer/profiles.json"),
            ConfigLocation.legacyProfilesFile("Windows 11", mapOf("APPDATA" to "C:/A"), Path("/h")),
        )
    }

    @Test
    fun `former profiles are copied once when there are none yet, and the old file stays`() {
        val legacy = dir.resolve("mqtt-explorer/profiles.json").also {
            Files.createDirectories(it.parent)
            it.writeText("""{"old":true}""")
        }
        val current = dir.resolve("mqtt-discover/profiles.json")

        assertTrue(ConfigLocation.migrateLegacyProfiles(current, legacy))

        assertEquals("""{"old":true}""", current.readText())
        assertEquals("""{"old":true}""", legacy.readText())
    }

    @Test
    fun `existing profiles are never overwritten by former ones`() {
        val legacy = dir.resolve("mqtt-explorer/profiles.json").also {
            Files.createDirectories(it.parent)
            it.writeText("""{"old":true}""")
        }
        val current = dir.resolve("mqtt-discover/profiles.json").also {
            Files.createDirectories(it.parent)
            it.writeText("""{"new":true}""")
        }

        assertFalse(ConfigLocation.migrateLegacyProfiles(current, legacy))

        assertEquals("""{"new":true}""", current.readText())
    }

    @Test
    fun `a failed copy leaves neither a profiles file nor a temporary file, so the next start tries again`() {
        val legacy = dir.resolve("mqtt-explorer/profiles.json").also { Files.createDirectories(it) }
        val current = dir.resolve("mqtt-discover/profiles.json")

        assertFailsWith<IOException> { ConfigLocation.migrateLegacyProfiles(current, legacy) }

        assertFalse(current.exists())
        assertEquals(emptyList(), Files.list(current.parent).use { it.toList() })
    }

    @Test
    fun `nothing happens without former profiles`() {
        val current = dir.resolve("mqtt-discover/profiles.json")

        assertFalse(ConfigLocation.migrateLegacyProfiles(current, dir.resolve("mqtt-explorer/profiles.json")))

        assertFalse(current.exists())
    }
}
