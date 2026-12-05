package app.mqttdiscover.diag

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BackoffPolicy
import app.mqttdiscover.mqtt.ConnectError
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.SecretKind
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.mqtt.SubscriptionManager
import app.mqttdiscover.profiles.ConfigLocation
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.ProfileStore
import app.mqttdiscover.profiles.ProfileTransfer
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.WillOptions
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.PublishService
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.SavedMessage
import app.mqttdiscover.publisher.SavedMessageStore
import app.mqttdiscover.publisher.TextFormat
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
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
        assertEquals(Path("/state/mqtt-discover"), ConfigLocation.logDirectory("Linux", mapOf("XDG_STATE_HOME" to "/state"), home))
        assertEquals(Path("/home/u/.local/state/mqtt-discover"), ConfigLocation.logDirectory("Linux", emptyMap(), home))
        assertEquals(
            Path("C:\\Users\\u\\AppData\\Local").resolve("mqtt-discover").resolve("logs"),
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
    fun `saved messages are logged by count, never by payload, name or property value`() {
        val logFile = assertNotNull(Logging.init(dir.resolve("logs")))
        val store = SavedMessageStore(dir.resolve("saved-messages.json"))
        val saved = store.save(
            SavedMessage(
                "", "p1", "named-secret", "plant/cmd", Payload.utf8("payload-secret"), TextFormat.TEXT, Qos.AT_LEAST_ONCE, false,
                DraftProperties(userProperties = listOf(UserProperty("k", "property-secret"))),
            ),
        )
        assertNotNull(store.load(saved.id))
        Logging.flush()
        val log = logFile.readText()
        assertTrue("Saved messages written: 1 messages" in log, log)
        listOf("payload-secret", "property-secret", "named-secret", "cGF5bG9hZC1zZWNyZXQ").forEach { assertFalse(it in log, it) }
    }

    @Test
    fun `profile import and export are logged by count, never by content`() {
        val logFile = assertNotNull(Logging.init(dir.resolve("logs")))
        val profile = sampleProfile().copy(
            username = "user-secret",
            will = WillOptions(enabled = true, topic = "plant/status", payload = "will-secret"),
        )
        val file = dir.resolve("export.json")
        ProfileTransfer.write(file, listOf(profile))
        ProfileTransfer.read(file)
        dir.resolve("broken.json").also {
            Files.writeString(it, "{\"format\":\"mqtt-discover-profiles\",\"formatVersion\":1,\"profiles\":[{\"user-secret\"")
        }
            .let(ProfileTransfer::read)
        Logging.flush()
        val log = logFile.readText()
        assertTrue("Exported 1 profiles" in log && "Read 1 profiles for import" in log, log)
        listOf("user-secret", "will-secret").forEach { assertFalse(it in log, it) }
    }

    @Test
    fun `a refused connect is logged with its message, not the error object`() = runTest {
        val logFile = assertNotNull(Logging.init(dir.resolve("logs")))
        val pki = TestPki(dir)
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val profile = sampleProfile(identity = IdentityReference.PemFiles(f.cert, f.key)).copy(trust = TrustConfig.CaFile(pki.caPem))
        val broker = FakeBroker().apply { connectResults.addLast(ConnectResult.Failed(ConnectError.Refused("Not authorized (0x87)"))) }
        val manager =
            ConnectionManager(
                broker,
                TlsMaterialLoader(),
                SessionSecrets(),
                this,
                ioDispatcher = StandardTestDispatcher(testScheduler),
            )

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
        assertEquals(dir.resolve("logs").resolve("mqtt-discover.log"), logFile)

        val pki = TestPki(dir)
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val profile = sampleProfile(identity = IdentityReference.PemFiles(f.cert, f.key))
            .copy(trust = TrustConfig.CaFile(pki.caPem), username = "operator", version = MqttVersion.V5)
        ProfileStore(dir.resolve("profiles.json")).save(ProfilesDocument(profiles = listOf(profile), lastActiveProfileId = profile.id))

        val d = StandardTestDispatcher(testScheduler)
        val secrets = SessionSecrets()
        val broker = FakeBroker()
        val manager = ConnectionManager(broker, TlsMaterialLoader(), secrets, this, ioDispatcher = d)
        val subscriptions = SubscriptionManager(manager, this)
        val publish = PublishService(manager, this, profileName = { "prod-eu" }, serializer = d)

        subscriptions.load(listOf(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)))
        manager.connect(profile)
        advanceUntilIdle()
        manager.provideSecret(profile.id, SecretKind.USERNAME_PASSWORD, "SECRET-password".toCharArray())
        advanceUntilIdle()
        publish.send(
            PublisherDraft(
                1,
                profile.id,
                "plant/line1/press",
                DraftPayload.Text("SECRET-payload", TextFormat.TEXT),
                Qos.AT_LEAST_ONCE,
                false,
                DraftProperties(
                    correlationText = "SECRET-correlation",
                    contentType = "SECRET-type",
                    responseTopic = "SECRET/reply",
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
