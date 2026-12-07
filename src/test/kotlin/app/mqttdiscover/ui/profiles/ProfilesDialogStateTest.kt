package app.mqttdiscover.ui.profiles

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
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
    fun `a failed save opens and marks the tab holding the invalid field`() {
        val cases = listOf<Pair<(EnvironmentProfile) -> EnvironmentProfile, ProfileTab>>(
            { p: EnvironmentProfile -> p.copy(host = "") } to ProfileTab.GENERAL,
            { p: EnvironmentProfile -> p.copy(transport = Transport.WebSocket("mqtt")) } to ProfileTab.GENERAL,
            { p: EnvironmentProfile -> p.copy(trust = TrustConfig.CaFile(Path.of(""))) } to ProfileTab.SECURITY,
            { p: EnvironmentProfile -> p.copy(identity = IdentityReference.Pkcs12(Path.of(""), null)) } to ProfileTab.SECURITY,
            { p: EnvironmentProfile -> p.copy(subscriptions = List(2) { SubscriptionSpec("a/#", Qos.AT_MOST_ONCE) }) } to
                ProfileTab.SUBSCRIPTIONS,
            { p: EnvironmentProfile -> p.copy(options = p.options.copy(keepAliveSeconds = -1)) } to ProfileTab.ADVANCED,
            { p: EnvironmentProfile -> p.copy(will = p.will.copy(enabled = true, topic = "")) } to ProfileTab.ADVANCED,
        )
        for ((breakIt, expected) in cases) {
            val s = state()
            s.select("2")
            s.update(breakIt)
            s.select("1")
            s.tab = ProfileTab.SUBSCRIPTIONS.takeIf { expected != it } ?: ProfileTab.GENERAL
            assertNull(s.save())
            assertEquals("2", s.selected.id)
            assertEquals(expected, s.tab, s.error)
            assertEquals(expected, s.errorTab, s.error)
        }
        val s = state()
        s.update { it.copy(host = "") }
        s.save()
        s.select("2")
        assertNull(s.errorTab, "choosing another profile clears the error")
        assertEquals(ProfileTab.GENERAL, s.tab, "and keeps the open tab")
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

    @Test
    fun `default port follows transport and security`() {
        val s = state()
        s.newProfile()
        assertEquals(8883, s.selected.port)
        s.setSecurity(SecurityMode.NONE)
        assertEquals(1883, s.selected.port)
        s.setWebSocket(true)
        assertEquals(8080, s.selected.port)
        assertEquals(Transport.WebSocket("/mqtt"), s.selected.transport)
        s.setSecurity(SecurityMode.TLS)
        assertEquals(8443, s.selected.port)
    }

    @Test
    fun `a typed port is kept`() {
        val s = state()
        s.update { it.copy(port = 1884) }
        s.setSecurity(SecurityMode.NONE)
        s.setWebSocket(true)
        assertEquals(1884, s.selected.port)
    }

    @Test
    fun `switching security keeps hidden values until save drops them`() {
        val s = state()
        val identity = s.selected.identity
        s.setSecurity(SecurityMode.NONE)
        s.setSecurity(SecurityMode.MTLS)
        assertEquals(identity, s.selected.identity)
        s.setSecurity(SecurityMode.NONE)
        val saved = assertNotNull(s.save()).first { it.id == "1" }
        assertNull(saved.trust)
        assertNull(saved.identity)
        assertEquals(identity, s.selected.identity)
    }

    @Test
    fun `file checks follow the security mode`() {
        val pki = TestPki(dir)
        val files = pki.writePem(pki.clientCert("mqtt-discover"), KeyFormat.PKCS8)
        val s = state()
        s.update { it.copy(trust = TrustConfig.CaFile(pki.caPem), identity = IdentityReference.PemFiles(files.cert, files.key)) }
        s.setSecurity(SecurityMode.TLS)
        assertEquals(setOf(FileField.CA), s.fileChecks.keys)
        s.setSecurity(SecurityMode.NONE)
        assertEquals(emptySet(), s.fileChecks.keys)
    }

    @Test
    fun `websocket path survives switching to tcp and back`() {
        val s = state()
        s.setWebSocket(true)
        s.setPath("/x")
        s.setWebSocket(false)
        assertEquals(Transport.Tcp, s.selected.transport)
        s.setWebSocket(true)
        assertEquals(Transport.WebSocket("/x"), s.selected.transport)
    }

    @Test
    fun `choosing websocket again keeps the path being edited`() {
        val s = state()
        s.setWebSocket(true)
        s.setPath("/x")
        s.setWebSocket(false)
        s.setWebSocket(true)
        s.setPath("/y")
        s.setWebSocket(true)
        assertEquals(Transport.WebSocket("/y"), s.selected.transport)
    }
}
