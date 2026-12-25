package app.mqttdiscover.profiles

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

class SettingsStoreTest {
    @Test
    fun `round trips non-ascii paths and keeps no secrets`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        val p = sampleProfile(identity = IdentityReference.Pkcs12(Path("C:/Users/Jürgen Ö/certs/client one.pfx"), "explorer"))
        val pem = sampleProfile(id = "2", name = "staging", identity = IdentityReference.PemFiles(Path("/c/a b.crt"), Path("/c/a b.key")))
            .copy(trust = TrustConfig.SystemStore, username = "svc")
        store.save(Settings(profiles = listOf(p, pem), lastActiveProfileId = p.id, window = WindowSettings(1600, 900, 0.56f)))
        val loaded = (store.load() as ProfileLoadResult.Loaded).settings
        assertEquals(listOf(p, pem), loaded.profiles)
        assertEquals(WindowSettings(1600, 900, 0.56f), loaded.window)
        val json = store.file.readText()
        assertFalse(json.contains("password", ignoreCase = true))
        assertTrue(Regex("\"schemaVersion\"\\s*:\\s*3").containsMatchIn(json))
        assertEquals(listOf("profiles.json"), dir.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `version 1 file loads as tcp mtls`(@TempDir dir: Path) {
        val f = dir.resolve("profiles.json").apply {
            writeText(
                """
                {
                  "schemaVersion" : 1,
                  "profiles" : [ {
                    "id" : "1",
                    "name" : "prod-eu",
                    "host" : "mqtt.prod-eu.internal",
                    "port" : 8883,
                    "clientId" : "mqtt-discover-prod-01",
                    "version" : "V5",
                    "trust" : { "type" : "caFile", "path" : "/certs/internal-root-ca.pem" },
                    "identity" : { "type" : "pkcs12", "bundle" : "/certs/prod-eu-client.pfx", "alias" : "explorer" },
                    "username" : null,
                    "subscriptions" : [ { "filter" : "plant/#", "qos" : "AT_LEAST_ONCE" }, { "filter" : "fleet/#", "qos" : "AT_MOST_ONCE" } ]
                  } ],
                  "lastActiveProfileId" : "1"
                }
                """.trimIndent(),
            )
        }
        val doc = (SettingsStore(f).load() as ProfileLoadResult.Loaded).settings
        val p = doc.profiles.single()
        assertEquals(sampleProfile(), p)
        assertEquals(Transport.Tcp, p.transport)
        assertEquals(SecurityMode.MTLS, p.security)
        SettingsStore(f).save(doc.copy(lastActiveProfileId = null))
        assertTrue(Regex("\"schemaVersion\"\\s*:\\s*3").containsMatchIn(f.readText()))
    }

    @Test
    fun `round trips every transport and security combination`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        val profiles = listOf(Transport.Tcp, Transport.WebSocket("/ws")).flatMap { t ->
            SecurityMode.entries.map { s ->
                sampleProfile(id = "$t-$s", name = "$t-$s").copy(transport = t, security = s).normalized()
            }
        }
        store.save(Settings(profiles = profiles, lastActiveProfileId = null))
        val loaded = (store.load() as ProfileLoadResult.Loaded).settings
        assertEquals(profiles, loaded.profiles)
        assertEquals(3, loaded.schemaVersion)
        assertEquals(null, loaded.profiles.first { it.security == SecurityMode.NONE }.trust)
    }

    @Test
    fun `version two gains the original settings and future files cannot be overwritten`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        val old = """{"schemaVersion":2,"profiles":[],"lastActiveProfileId":null}"""
        store.file.writeText(old)
        val loaded = assertIs<ProfileLoadResult.Loaded>(store.load()).settings
        assertEquals(3, loaded.schemaVersion)
        val future = old.replace(":2,", ":4,")
        store.file.writeText(future)
        assertIs<ProfileLoadResult.Unsupported>(store.load())
        kotlin.test.assertFailsWith<java.io.IOException> { store.save(loaded) }
        assertEquals(future, store.file.readText())
    }

    @Test
    fun `the theme round-trips and an older document reads none`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        store.save(Settings(profiles = emptyList(), lastActiveProfileId = null, theme = "catppuccin-mocha"))
        assertEquals("catppuccin-mocha", (store.load() as ProfileLoadResult.Loaded).settings.theme)
        store.file.writeText("""{"schemaVersion": 3, "profiles": []}""")
        assertEquals(null, (store.load() as ProfileLoadResult.Loaded).settings.theme)
    }

    @Test
    fun `tree layouts round-trip and an older document reads none`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        val layouts = mapOf("1" to TreeLayout(setOf(TreeColumn.LAST, TreeColumn.PREVIEW), 150), "2" to TreeLayout())
        store.save(Settings(profiles = listOf(sampleProfile()), lastActiveProfileId = "1", treeLayouts = layouts))
        assertEquals(layouts, (store.load() as ProfileLoadResult.Loaded).settings.treeLayouts)
        store.save(Settings(profiles = listOf(sampleProfile()), lastActiveProfileId = "1"))
        val older = (store.load() as ProfileLoadResult.Loaded).settings
        assertEquals(null, older.treeLayouts)
        assertEquals(CURRENT_SCHEMA_VERSION, older.schemaVersion)
    }

    @Test
    fun `a file written before the rename still loads and the format keeps its field names`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("profiles.json"))
        store.file.writeText(
            """
            {
              "schemaVersion" : 3,
              "profiles" : [ ],
              "lastActiveProfileId" : null,
              "window" : { "width" : 1600, "height" : 900, "treeWidthFraction" : 0.5 },
              "theme" : "catppuccin-latte"
            }
            """.trimIndent(),
        )
        val loaded = (store.load() as ProfileLoadResult.Loaded).settings
        assertEquals(WindowSettings(1600, 900, 0.5f), loaded.window)
        assertEquals("catppuccin-latte", loaded.theme)

        val layouts = mapOf("1" to TreeLayout(topicWidthDp = 150))
        store.save(loaded.copy(profiles = listOf(sampleProfile()), lastActiveProfileId = "1", treeLayouts = layouts))
        val keys = Regex("^  \"(\\w+)\"", RegexOption.MULTILINE).findAll(store.file.readText()).map { it.groupValues[1] }.toSet()
        assertEquals(
            setOf(
                "schemaVersion",
                "profiles",
                "lastActiveProfileId",
                "window",
                "workspaces",
                "selectedWorkspaceId",
                "treeLayouts",
                "theme",
            ),
            keys,
        )
    }

    @Test
    fun `missing file is NotFound`(@TempDir dir: Path) {
        assertEquals(ProfileLoadResult.NotFound, SettingsStore(dir.resolve("nested/profiles.json")).load())
    }

    @Test
    fun `save creates parent directories`(@TempDir dir: Path) {
        val store = SettingsStore(dir.resolve("a/b/profiles.json"))
        store.save(Settings(profiles = emptyList(), lastActiveProfileId = null))
        assertTrue(store.file.exists())
    }

    @Test
    fun `malformed file is reported and never overwritten`(@TempDir dir: Path) {
        val f = dir.resolve("profiles.json").apply { writeText("{ broken") }
        assertIs<ProfileLoadResult.Malformed>(SettingsStore(f).load())
        assertEquals("{ broken", f.readText())
        val moved = SettingsStore(f).quarantineBrokenFile()
        assertTrue(moved.name.startsWith("profiles.json.broken-"))
        assertFalse(f.exists())
    }
}
