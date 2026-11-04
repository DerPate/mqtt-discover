package app.mqttexplorer.diag

import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.core.Qos
import app.mqttexplorer.core.SubscriptionSpec
import app.mqttexplorer.mqtt.BackoffPolicy
import app.mqttexplorer.mqtt.ConnectError
import app.mqttexplorer.mqtt.ConnectResult
import app.mqttexplorer.mqtt.ConnectionManager
import app.mqttexplorer.mqtt.SecretKind
import app.mqttexplorer.mqtt.SessionSecrets
import app.mqttexplorer.mqtt.SubscriptionManager
import app.mqttexplorer.profiles.ConfigLocation
import app.mqttexplorer.profiles.IdentityReference
import app.mqttexplorer.profiles.ProfileStore
import app.mqttexplorer.profiles.ProfilesDocument
import app.mqttexplorer.profiles.TrustConfig
import app.mqttexplorer.profiles.sampleProfile
import app.mqttexplorer.publisher.DraftPayload
import app.mqttexplorer.publisher.DraftProperties
import app.mqttexplorer.publisher.PublishService
import app.mqttexplorer.publisher.PublisherDraft
import app.mqttexplorer.publisher.TextFormat
import app.mqttexplorer.core.UserProperty
import app.mqttexplorer.testing.FakeBroker
import app.mqttexplorer.testing.KeyFormat
import app.mqttexplorer.testing.TestPki
import app.mqttexplorer.tls.TlsMaterialLoader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LoggingTest {
    @TempDir
    lateinit var dir: Path

    @AfterEach
    fun reset() = Logging.close()

    @Test
    fun `log directory per OS`() {
        val home = Path("/home/u")
        assertEquals(Path("/state/mqtt-explorer"), ConfigLocation.logDirectory("Linux", mapOf("XDG_STATE_HOME" to "/state"), home))
        assertEquals(Path("/home/u/.local/state/mqtt-explorer"), ConfigLocation.logDirectory("Linux", emptyMap(), home))
        assertEquals(
            Path("C:\\Users\\u\\AppData\\Local").resolve("mqtt-explorer").resolve("logs"),
            ConfigLocation.logDirectory("Windows 11", mapOf("LOCALAPPDATA" to "C:\\Users\\u\\AppData\\Local"), home),
        )
    }

    @Test
    fun `an unwritable directory turns logging off without failing`() {
        val file = Files.writeString(dir.resolve("not-a-dir"), "x")
        assertNull(Logging.init(file.resolve("logs")))
        assertEquals("Logging is off: ${file.resolve("logs")} isn’t writable.", Logging.warning(file.resolve("logs")))
    }

    @Test
    fun `a refused connect is logged with its message, not the error object`() = runTest {
        val logFile = assertNotNull(Logging.init(dir.resolve("logs")))
        val pki = TestPki(dir)
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val profile = sampleProfile(identity = IdentityReference.PemFiles(f.cert, f.key)).copy(trust = TrustConfig.CaFile(pki.caPem))
        val broker = FakeBroker().apply { connectResults.addLast(ConnectResult.Failed(ConnectError.Refused("Not authorized (0x87)"))) }
        val manager = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = StandardTestDispatcher(testScheduler))

        manager.connect(profile)
        advanceUntilIdle()
        Logging.flush()

        val log = logFile.readText()
        assertTrue("Connection to prod-eu failed: The broker refused the connection: Not authorized (0x87)." in log, log)
        assertFalse("Refused(" in log, log)
    }

    @Test
    fun `events are logged with topic and size but never payloads, passwords or property values`() = runTest {
        val logFile = assertNotNull(Logging.init(dir.resolve("logs")))
        assertEquals(dir.resolve("logs").resolve("mqtt-explorer.log"), logFile)

        val pki = TestPki(dir)
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val profile = sampleProfile(identity = IdentityReference.PemFiles(f.cert, f.key))
            .copy(trust = TrustConfig.CaFile(pki.caPem), username = "operator", version = MqttVersion.V5)
        ProfileStore(dir.resolve("profiles.json")).save(ProfilesDocument(profiles = listOf(profile), lastActiveProfileId = profile.id))

        val d = StandardTestDispatcher(testScheduler)
        val secrets = SessionSecrets()
        val broker = FakeBroker()
        val manager = ConnectionManager(broker, TlsMaterialLoader(), secrets, this, BackoffPolicy(), ioDispatcher = d)
        val subscriptions = SubscriptionManager(manager, this)
        val publish = PublishService(manager, this, profileName = { "prod-eu" }, serializer = d)

        subscriptions.load(listOf(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)))
        manager.connect(profile)
        advanceUntilIdle()
        manager.provideSecret(profile.id, SecretKind.USERNAME_PASSWORD, "SECRET-password".toCharArray())
        advanceUntilIdle()
        publish.send(
            PublisherDraft(
                1, profile.id, "plant/line1/press", DraftPayload.Text("SECRET-payload", TextFormat.TEXT), Qos.AT_LEAST_ONCE, false,
                DraftProperties(
                    correlationText = "SECRET-correlation", contentType = "SECRET-type", responseTopic = "SECRET/reply",
                    userProperties = listOf(UserProperty("SECRET-name", "SECRET-value")),
                ),
            ),
            MqttVersion.V5,
        )
        advanceUntilIdle()
        manager.disconnect()
        advanceUntilIdle()
        Logging.flush()
        coroutineContext.cancelChildren() // the subscription manager collects connections for as long as it lives

        val log = logFile.readText()
        assertFalse("SECRET" in log, log)
        assertTrue(Regex("Connecting to mqtt.prod-eu.internal:8883 .*prod-eu").containsMatchIn(log), log)
        assertTrue("Connected to prod-eu" in log, log)
        assertTrue("Subscribed plant/# QoS 1: granted QoS 1" in log, log)
        assertTrue("Published to plant/line1/press on prod-eu: 14 bytes, QoS 1, retain false" in log, log)
        assertTrue("Disconnected from prod-eu" in log, log)
        assertTrue("Profiles saved to ${dir.resolve("profiles.json")}" in log, log)
    }
}
