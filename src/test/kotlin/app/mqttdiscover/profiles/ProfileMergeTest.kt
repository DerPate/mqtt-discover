package app.mqttdiscover.profiles

import app.mqttdiscover.AppGraph
import app.mqttdiscover.mqtt.SecretIdentity
import app.mqttdiscover.mqtt.SecretKind
import app.mqttdiscover.testing.FakeBroker
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileMergeTest {
    @TempDir
    lateinit var dir: Path

    private val prod = sampleProfile(id = "1", name = "prod-eu")
    private val staging = sampleProfile(id = "2", name = "staging")
    private val importedProd = prod.copy(host = "prod-v2.example.test")
    private val plantWest = sampleProfile(id = "3", name = "plant-west").copy(host = "west.example.test")

    private fun preview(existing: List<EnvironmentProfile> = listOf(prod, staging), revision: Long = 7) =
        ProfileMerge.preview(existing, listOf(importedProd, plantWest), revision)

    @Test
    fun `items are matched by profile id and offer the right choices`() {
        val p = preview()
        assertEquals(listOf("1", "3"), p.items.map { it.key })
        assertEquals(prod, p.items[0].existing)
        assertNull(p.items[1].existing)
        assertEquals(ImportChoice.KEEP, p.items[0].defaultChoice)
        assertEquals(ImportChoice.ADD, p.items[1].defaultChoice)
    }

    @Test
    fun `replace, copy and keep produce one validated list and leave unselected profiles alone`() {
        val p = preview()
        val replaced = assertIs<MergeResult.Applied>(
            ProfileMerge.apply(
                listOf(prod, staging),
                7,
                p,
                mapOf(
                    "1" to ImportChoice.REPLACE,
                    "3" to ImportChoice.ADD,
                ),
            ),
        )
        assertEquals(listOf(importedProd, staging, plantWest), replaced.profiles)

        val copied = assertIs<MergeResult.Applied>(
            ProfileMerge.apply(
                listOf(prod, staging),
                7,
                p,
                mapOf(
                    "1" to ImportChoice.COPY,
                    "3" to ImportChoice.KEEP,
                ),
            ),
        )
        val copy = copied.profiles.last()
        assertEquals("1-copy-1", copy.id)
        assertEquals("prod-eu (copy 1)", copy.name)
        assertEquals(listOf(prod, staging), copied.profiles.dropLast(1))

        val existingCopy = prod.copy(id = "1-copy-1", name = "prod-eu (copy 1)")
        val second = assertIs<MergeResult.Applied>(
            ProfileMerge.apply(
                listOf(prod, existingCopy),
                7,
                preview(listOf(prod, existingCopy)),
                mapOf(
                    "1" to ImportChoice.COPY,
                    "3" to ImportChoice.KEEP,
                ),
            ),
        )
        assertEquals("1-copy-2" to "prod-eu (copy 2)", second.profiles.last().let { it.id to it.name })

        val kept = assertIs<MergeResult.Applied>(ProfileMerge.apply(listOf(prod, staging), 7, p, emptyMap()))
        assertEquals(listOf(prod, staging, plantWest), kept.profiles, "defaults: keep conflicts, add new profiles")
    }

    @Test
    fun `an edit after the preview makes it stale instead of overwriting the edit`() {
        val p = preview(revision = 7)
        assertIs<MergeResult.Stale>(
            ProfileMerge.apply(listOf(prod.copy(name = "edited"), staging), 8, p, mapOf("1" to ImportChoice.REPLACE)),
        )
    }

    @Test
    fun `a result that would not validate is refused as a whole`() {
        val clash = plantWest.copy(name = "staging")
        val p = ProfileMerge.preview(listOf(prod, staging), listOf(clash), 1)
        val r = assertIs<MergeResult.Invalid>(ProfileMerge.apply(listOf(prod, staging), 1, p, mapOf("3" to ImportChoice.ADD)))
        assertTrue("staging" in r.message, r.message)
    }

    @Test
    fun importReplacementDoesNotConnectOrReuseOldEndpointCredentials() {
        val broker = FakeBroker()
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            val withUser = prod.copy(username = "operator")
            graph.profileStore.save(ProfilesDocument(profiles = listOf(withUser, staging), lastActiveProfileId = "1"))
            graph.secrets.put(SecretIdentity.of(withUser), SecretKind.USERNAME_PASSWORD, "old-endpoint-password".toCharArray())

            val replacement = withUser.copy(host = "prod-v2.example.test")
            val p = ProfileMerge.preview(listOf(withUser, staging), listOf(replacement), 1)
            val result =
                assertIs<MergeResult.Applied>(ProfileMerge.apply(listOf(withUser, staging), 1, p, mapOf("1" to ImportChoice.REPLACE)))
            graph.profileStore.save(ProfilesDocument(profiles = result.profiles, lastActiveProfileId = "1"))

            assertEquals(0, broker.connections.size)
            assertNull(graph.secrets.get(SecretIdentity.of(replacement), SecretKind.USERNAME_PASSWORD))
            assertNull(graph.secrets.get(SecretIdentity.of(withUser), SecretKind.USERNAME_PASSWORD), "the old endpoint's password is gone")
            assertEquals(listOf(staging), result.profiles.filter { it.id != "1" })
        } finally {
            graph.shutdown()
        }
    }
}
