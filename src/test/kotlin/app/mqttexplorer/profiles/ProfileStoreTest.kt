package app.mqttexplorer.profiles

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProfileStoreTest {
    @Test
    fun `round trips non-ascii paths and keeps no secrets`(@TempDir dir: Path) {
        val store = ProfileStore(dir.resolve("profiles.json"))
        val p = sampleProfile(identity = IdentityReference.Pkcs12(Path("C:/Users/Jürgen Ö/certs/client one.pfx"), "explorer"))
        val pem = sampleProfile(id = "2", name = "staging", identity = IdentityReference.PemFiles(Path("/c/a b.crt"), Path("/c/a b.key")))
            .copy(trust = TrustConfig.SystemStore, username = "svc")
        store.save(ProfilesDocument(profiles = listOf(p, pem), lastActiveProfileId = p.id, window = WindowSettings(1600, 900, 0.56f)))
        val loaded = (store.load() as ProfileLoadResult.Loaded).doc
        assertEquals(listOf(p, pem), loaded.profiles)
        assertEquals(WindowSettings(1600, 900, 0.56f), loaded.window)
        val json = store.file.readText()
        assertFalse(json.contains("password", ignoreCase = true))
        assertTrue(Regex("\"schemaVersion\"\\s*:\\s*1").containsMatchIn(json))
        assertEquals(listOf("profiles.json"), dir.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `missing file is NotFound`(@TempDir dir: Path) {
        assertEquals(ProfileLoadResult.NotFound, ProfileStore(dir.resolve("nested/profiles.json")).load())
    }

    @Test
    fun `save creates parent directories`(@TempDir dir: Path) {
        val store = ProfileStore(dir.resolve("a/b/profiles.json"))
        store.save(ProfilesDocument(profiles = emptyList(), lastActiveProfileId = null))
        assertTrue(store.file.exists())
    }

    @Test
    fun `malformed file is reported and never overwritten`(@TempDir dir: Path) {
        val f = dir.resolve("profiles.json").apply { writeText("{ broken") }
        assertIs<ProfileLoadResult.Malformed>(ProfileStore(f).load())
        assertEquals("{ broken", f.readText())
        val moved = ProfileStore(f).quarantineBrokenFile()
        assertTrue(moved.name.startsWith("profiles.json.broken-"))
        assertFalse(f.exists())
    }
}
