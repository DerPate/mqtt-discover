package app.mqttdiscover.ui.profiles

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.FileCheck
import app.mqttdiscover.tls.TlsMaterialLoader
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfilesDialogStateTest {
    @TempDir
    lateinit var dir: Path
    private val prod = sampleProfile(id = "1", name = "prod-eu")
    private val staging = sampleProfile(id = "2", name = "staging")
    private fun state(active: String? = "1") = ProfilesDialogState(listOf(prod, staging), active, TlsMaterialLoader())

    @Test
    fun `cannot delete the active profile`() {
        val s = state()
        s.select("1")
        s.delete()
        assertEquals("This is the active profile. Switch to another profile before deleting it.", s.error)
        assertEquals(2, s.profiles.size)
        s.select("2")
        assertNull(s.error)
        s.delete()
        assertEquals(listOf("1"), s.profiles.map { it.id })
        assertEquals("1", s.selected.id)
    }

    @Test
    fun `duplicate appends copy and gets a fresh id`() {
        val s = state()
        s.select("1")
        s.duplicate()
        val copy = s.profiles.last()
        assertEquals("prod-eu (copy)", copy.name)
        assertNotEquals("1", copy.id)
        assertEquals(copy.id, s.selected.id)
        assertEquals(prod.copy(id = copy.id, name = copy.name), copy)
    }

    @Test
    fun `new profile has mockup defaults`() {
        val s = state()
        s.newProfile()
        val p = s.selected
        assertEquals("New profile", p.name)
        assertEquals(8883, p.port)
        assertTrue(p.clientId.matches(Regex("mqtt-discover-\\d{3}")), p.clientId)
        assertEquals(emptyList(), p.subscriptions)
    }

    @Test
    fun `save is blocked by validation and selects the offending profile`() {
        val s = state()
        s.select("2")
        s.update { it.copy(host = "") }
        s.select("1")
        assertNull(s.save())
        assertEquals("2", s.selected.id)
        assertEquals("Enter the broker host.", s.error)
        s.update {
            it.copy(
                host = "h",
                subscriptions = listOf(SubscriptionSpec("a/#", Qos.AT_MOST_ONCE), SubscriptionSpec("a/#", Qos.AT_LEAST_ONCE)),
            )
        }
        assertNull(s.save())
        assertEquals("a/# is listed twice.", s.error)
        s.update { it.copy(subscriptions = emptyList()) }
        assertEquals(listOf("prod-eu", "staging"), s.save()?.map { it.name })
        assertNull(s.error)
    }

    @Test
    fun `file checks update when a path changes`() {
        val pki = TestPki(dir)
        val files = pki.writePem(pki.clientCert("mqtt-discover"), KeyFormat.PKCS8)
        val s = state()
        s.select("1")
        s.update { it.copy(trust = TrustConfig.CaFile(pki.caPem), identity = IdentityReference.PemFiles(files.cert, files.key)) }
        assertIs<FileCheck.Ok>(s.fileChecks[FileField.CA])
        assertEquals(FileCheck.Ok("✓ Private key, PKCS#8, unencrypted · RSA 2048"), s.fileChecks[FileField.KEY])
        assertNotNull(s.fileChecks[FileField.CERT])
        s.update { it.copy(identity = IdentityReference.PemFiles(files.cert, dir.resolve("gone.key"))) }
        assertEquals(FileCheck.Problem("File not found. Check the path or choose the file again."), s.fileChecks[FileField.KEY])
    }
}
