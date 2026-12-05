package app.mqttdiscover.profiles

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.PayloadEncoding
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProfileTransferTest {
    @TempDir
    lateinit var dir: Path

    private val withSettings = sampleProfile().copy(
        username = "operator",
        options = ConnectionOptions(keepAliveSeconds = 45, cleanStart = false, sessionExpirySeconds = 600),
        will = WillOptions(
            enabled = true,
            topic = "plant/status",
            payload = "00ff",
            encoding = PayloadEncoding.HEX,
            qos = Qos.AT_LEAST_ONCE,
        ),
        identity = IdentityReference.Pkcs12(Path("C:\\certs\\client.pfx"), "explorer"),
    )

    @Test
    fun `exported profiles read back with every setting and paths exactly as written`() {
        val file = dir.resolve("profiles-export.json")
        ProfileTransfer.write(file, listOf(withSettings, sampleProfile(id = "2", name = "staging")))
        val read = assertIs<ImportRead.Ok>(ProfileTransfer.read(file))
        assertEquals(listOf(withSettings, sampleProfile(id = "2", name = "staging")), read.profiles)
        val text = file.readText()
        assertTrue("\"formatVersion\" : 1" in text || "\"formatVersion\":1" in text, text)
        assertTrue("C:\\\\certs\\\\client.pfx" in text, "a Windows path stays a string on any platform")
        listOf("password", "BEGIN", "secret").forEach { assertFalse(it in text, it) }
    }

    @Test
    fun `local files that are missing are reported without blocking the transfer`() {
        val file = dir.resolve("x.json")
        ProfileTransfer.write(file, listOf(withSettings))
        val read = assertIs<ImportRead.Ok>(ProfileTransfer.read(file))
        assertEquals(setOf(Path("C:\\certs\\client.pfx"), Path("/certs/internal-root-ca.pem")), read.missingFiles.getValue("1").toSet())
    }

    @Test
    fun `unknown formats, newer versions, duplicate ids and oversized files are refused`() {
        fun failure(json: String) =
            assertIs<ImportRead.Failed>(ProfileTransfer.read(dir.resolve("in.json").also { it.writeText(json) })).message
        assertEquals("This is not an MQTT Discover profile export.", failure("""{"profiles":[]}"""))
        assertEquals(
            "This export needs a newer MQTT Discover (format version 2).",
            failure("""{"format":"mqtt-discover-profiles","formatVersion":2,"profiles":[]}"""),
        )
        val two = dir.resolve("two.json")
        ProfileTransfer.write(two, listOf(sampleProfile(id = "1", name = "a"), sampleProfile(id = "2", name = "b")))
        two.writeText(Regex("\"id\"\\s*:\\s*\"2\"").replace(two.readText(), "\"id\" : \"1\""))
        assertEquals("The export contains profile ID 1 more than once.", assertIs<ImportRead.Failed>(ProfileTransfer.read(two)).message)
        val huge = dir.resolve("huge.json").also { Files.write(it, ByteArray(16 * 1024 * 1024 + 1)) }
        assertEquals("Profile exports are limited to 16,777,216 bytes.", assertIs<ImportRead.Failed>(ProfileTransfer.read(huge)).message)
        assertIs<ImportRead.Failed>(ProfileTransfer.read(dir.resolve("missing.json")))
    }

    @Test
    fun `exports keep to the limits so every export can be imported`() {
        val many = (1..101).map { sampleProfile(id = "$it", name = "p$it") }
        val e = assertFailsWith<ProfileTransferException> { ProfileTransfer.write(dir.resolve("many.json"), many) }
        assertEquals("Exports are limited to 100 profiles.", e.message)
        ProfileTransfer.write(dir.resolve("hundred.json"), many.take(100))
        assertEquals(100, assertIs<ImportRead.Ok>(ProfileTransfer.read(dir.resolve("hundred.json"))).profiles.size)
    }

    @Test
    fun `an invalid profile in the file is refused with its name`() {
        val bad = withSettings.copy(
            version = MqttVersion.V3_1_1,
            will = withSettings.will.copy(properties = WillProperties(delaySeconds = 3)),
        )
        val file = dir.resolve("bad.json")
        ProfileTransfer.write(file, listOf(bad))
        assertEquals(
            "prod-eu: Remove the MQTT 5 Will properties and delay, or switch back to MQTT 5.",
            assertIs<ImportRead.Failed>(ProfileTransfer.read(file)).message,
        )
    }

    @Test
    fun `a failed export reports the write error even when its part file cannot be removed`() {
        val file = dir.resolve("profiles-export.json")
        Files.createDirectories(dir.resolve("profiles-export.json.part").resolve("blocker"))
        val e = assertFailsWith<ProfileTransferException> { ProfileTransfer.write(file, listOf(sampleProfile())) }
        assertTrue(e.message!!.startsWith("The profiles could not be exported"), e.message)
    }
}
