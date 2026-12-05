package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionManagerTest {
    @TempDir
    lateinit var dir: Path
    private val pki by lazy { TestPki(dir) }
    private val broker = FakeBroker()

    private fun pemProfile(id: String = "1", name: String = "prod-eu"): EnvironmentProfile {
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        return sampleProfile(
            id = id,
            name = name,
            identity = IdentityReference.PemFiles(f.cert, f.key),
        ).copy(trust = TrustConfig.CaFile(pki.caPem))
    }

    private fun TestScope.manager(): ConnectionManager {
        val d = StandardTestDispatcher(testScheduler)
        return ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, ioDispatcher = d)
    }

    private fun TestScope.states(m: ConnectionManager): List<ConnectionState> {
        val out = CopyOnWriteArrayList<ConnectionState>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { m.state.collect { out += it } }
        return out
    }

    @Test
    fun profileIdentityChangeInvalidatesFutureSecretsButKeepsRecoveryCopy() = runTest {
        val cache = SessionSecrets()
        val manager = ConnectionManager(broker, TlsMaterialLoader(), cache, this, ioDispatcher = StandardTestDispatcher(testScheduler))
        val profile = sampleProfile().copy(security = SecurityMode.NONE, username = "old")
        manager.connect(profile)
        runCurrent()
        manager.provideSecret(profile.id, SecretKind.USERNAME_PASSWORD, "original".toCharArray())
        advanceUntilIdle()
        val owned = assertNotNull(broker.receivedPassword)
        val changed = profile.copy(username = "new")
        cache.retainProfiles(listOf(changed))
        assertNull(cache.get(SecretIdentity.of(changed), SecretKind.USERNAME_PASSWORD))
        broker.last.loseConnection()
        advanceUntilIdle()
        assertEquals("original", String(assertNotNull(broker.receivedPassword)))
        manager.connect(changed)
        advanceUntilIdle()
        assertIs<ConnectionState.SecretRequired>(manager.state.value)
        assertTrue(owned.all { it == '\u0000' })
    }

    @Test
    fun `recovery can be disabled or limited to the exact saved number and delay`() = runTest {
        val m = manager()
        val p = sampleProfile().copy(security = SecurityMode.NONE)
        m.connect(p.copy(options = p.options.copy(autoReconnect = false)))
        runCurrent()
        broker.last.loseConnection()
        advanceUntilIdle()
        assertEquals(1, broker.connections.size)
        assertFalse(m.state.value is ConnectionState.Reconnecting)
        m.connect(p.copy(options = p.options.copy(reconnectAttempts = 2, initialDelaySeconds = 2, maxDelaySeconds = 3)))
        runCurrent()
        repeat(2) { broker.connectResults.add(ConnectResult.Failed(ConnectError.Other("offline"))) }
        broker.last.loseConnection()
        runCurrent()
        assertEquals(2000L, assertIs<ConnectionState.Reconnecting>(m.state.value).nextAttemptInMs)
        advanceTimeBy(2000)
        runCurrent()
        assertEquals(3000L, assertIs<ConnectionState.Reconnecting>(m.state.value).nextAttemptInMs)
        advanceUntilIdle()
        assertIs<ConnectionState.Error>(m.state.value)
        assertEquals(4, broker.connections.size)
    }

    @Test
    fun `connect emits Connecting then Connected`() = runTest {
        val m = manager()
        val seen = states(m)
        runCurrent()
        m.connect(pemProfile())
        advanceUntilIdle()
        runCurrent() // the collector lives in backgroundScope, which advanceUntilIdle does not drive
        assertIs<ConnectionState.Disconnected>(seen[0])
        assertEquals(ConnectionState.Connecting("1"), seen[1])
        assertIs<ConnectionState.Connected>(seen.last())
        assertEquals(broker.last, m.activeConnection)
    }

    @Test
    fun `connected state carries a snapshot of the endpoint it was established with`() = runTest {
        val m = manager()
        val p = pemProfile()
        m.connect(p)
        advanceUntilIdle()
        val live = (m.state.value as ConnectionState.Connected).live!!
        assertEquals(LiveConnectionInfo.of(p, (m.state.value as ConnectionState.Connected).version), live)
        assertEquals(p.host, live.host)
        assertEquals(p.port, live.port)
        assertEquals(p.name, live.profileName)
    }

    @Test
    fun `profile without security connects without loading tls or asking for a key password`() = runTest {
        val m = manager()
        val seen = states(m)
        runCurrent()
        val gone = dir.resolve("gone.pfx")
        m.connect(sampleProfile(identity = IdentityReference.Pkcs12(gone, null)).copy(security = SecurityMode.NONE))
        advanceUntilIdle()
        runCurrent()
        assertIs<ConnectionState.Connected>(seen.last())
        assertTrue(seen.none { it is ConnectionState.SecretRequired })
        assertNull(broker.receivedTls)
    }

    @Test
    fun `connected state says whether the live connection is unencrypted to a remote host`() = runTest {
        val m = manager()
        val plain = sampleProfile().copy(security = SecurityMode.NONE, trust = null, identity = null)
        m.connect(plain.copy(host = "192.168.1.5"))
        advanceUntilIdle()
        assertTrue(assertIs<ConnectionState.Connected>(m.state.value).unencryptedRemote)
        m.connect(plain.copy(id = "2", host = "localhost"))
        advanceUntilIdle()
        assertFalse(assertIs<ConnectionState.Connected>(m.state.value).unencryptedRemote)
        m.connect(pemProfile(id = "3"))
        advanceUntilIdle()
        assertFalse(assertIs<ConnectionState.Connected>(m.state.value).unencryptedRemote)
    }

    @Test
    fun `tls profile ignores a leftover bundle and asks no bundle password`() = runTest {
        val m = manager()
        val seen = states(m)
        runCurrent()
        val bundle = pki.writePkcs12("explorer" to pki.clientCert("explorer"), password = "pw".toCharArray())
        m.connect(
            sampleProfile(identity = IdentityReference.Pkcs12(bundle, null))
                .copy(security = SecurityMode.TLS, trust = TrustConfig.CaFile(pki.caPem)),
        )
        advanceUntilIdle()
        runCurrent()
        assertIs<ConnectionState.Connected>(seen.last())
        assertTrue(seen.none { it is ConnectionState.SecretRequired })
        val tls = assertNotNull(broker.receivedTls)
        assertNull(tls.keyManagerFactory)
        assertNotNull(tls.trustManagerFactory)
    }

    @Test
    fun `PFX without a cached password asks for it, wrong password asks again with the error`() = runTest {
        val pw = "s3cret".toCharArray()
        val bundle = pki.writePkcs12("explorer" to pki.clientCert("explorer"), password = pw)
        val p = sampleProfile(identity = IdentityReference.Pkcs12(bundle, "explorer")).copy(trust = TrustConfig.CaFile(pki.caPem))
        val m = manager()
        m.connect(p)
        advanceUntilIdle()
        assertEquals(ConnectionState.SecretRequired("1", SecretKind.BUNDLE_PASSWORD, bundle, null), m.state.value)
        m.provideSecret("1", SecretKind.BUNDLE_PASSWORD, "wrong".toCharArray())
        advanceUntilIdle()
        assertEquals(
            ConnectionState.SecretRequired("1", SecretKind.BUNDLE_PASSWORD, bundle, "Wrong password. The bundle could not be opened."),
            m.state.value,
        )
        m.provideSecret("1", SecretKind.BUNDLE_PASSWORD, "s3cret".toCharArray())
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value)
        m.disconnect()
        advanceUntilIdle()
        m.connect(p)
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value, "password is cached for the session")
    }

    @Test
    fun `cancelling the password prompt returns to Disconnected`() = runTest {
        val bundle = pki.writePkcs12("explorer" to pki.clientCert("explorer"), password = "pw".toCharArray())
        val m = manager()
        m.connect(sampleProfile(identity = IdentityReference.Pkcs12(bundle, null)))
        advanceUntilIdle()
        m.cancelSecretPrompt()
        assertEquals(ConnectionState.Disconnected, m.state.value)
    }

    @Test
    fun `username password is requested and passed to the connection`() = runTest {
        val m = manager()
        m.connect(pemProfile().copy(username = "svc"))
        advanceUntilIdle()
        assertEquals(ConnectionState.SecretRequired("1", SecretKind.USERNAME_PASSWORD, null, null), m.state.value)
        m.provideSecret("1", SecretKind.USERNAME_PASSWORD, "pw".toCharArray())
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value)
        assertEquals("pw", String(broker.receivedPassword!!))
    }

    @Test
    fun `lost connection reconnects with backoff 1s 2s 4s and gives up after 10 attempts`() = runTest {
        val m = manager()
        m.connect(pemProfile())
        advanceUntilIdle()
        repeat(10) { broker.connectResults.addLast(ConnectResult.Failed(ConnectError.Unreachable("h", 1))) }
        broker.last.loseConnection()
        runCurrent()
        assertEquals(ConnectionState.Reconnecting("1", 1, 1_000), m.state.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(ConnectionState.Reconnecting("1", 2, 2_000), m.state.value)
        advanceTimeBy(2_001)
        runCurrent()
        assertEquals(ConnectionState.Reconnecting("1", 3, 4_000), m.state.value)
        advanceUntilIdle()
        assertEquals(ConnectionState.Error("1", ConnectError.Unreachable("h", 1)), m.state.value)
        assertEquals(1 + 10, broker.connections.size)
    }

    @Test
    fun `reconnect to the same profile keeps the generation`() = runTest {
        val m = manager()
        m.connect(pemProfile())
        advanceUntilIdle()
        val gen = m.generation.value
        broker.last.loseConnection()
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value)
        assertEquals(gen, m.generation.value)
        assertEquals(broker.last, m.activeConnection)
    }

    @Test
    fun `user disconnect cancels pending reconnect`() = runTest {
        val m = manager()
        m.connect(pemProfile())
        advanceUntilIdle()
        broker.last.loseConnection()
        runCurrent()
        assertIs<ConnectionState.Reconnecting>(m.state.value)
        m.disconnect()
        advanceUntilIdle()
        assertEquals(ConnectionState.Disconnected, m.state.value)
        assertEquals(1, broker.connections.size)
    }

    @Test
    fun `switch increments generation, emits workspace reset and closes the old connection`() = runTest {
        val m = manager()
        val resets = mutableListOf<Generation>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { m.workspaceResets.collect { resets += it } }
        m.connect(pemProfile())
        advanceUntilIdle()
        val old = broker.last
        val before = m.generation.value
        val staging = pemProfile(id = "2", name = "staging")
        m.switchTo(staging)
        advanceUntilIdle()
        assertEquals(before.next(), m.generation.value)
        assertEquals(listOf(before.next()), resets)
        assertTrue(old.disconnected)
        assertEquals(
            ConnectionState.Connected(
                "2",
                broker.last.version,
                (m.state.value as ConnectionState.Connected).capabilities,
                live = LiveConnectionInfo.of(staging, broker.last.version),
            ),
            m.state.value,
        )
        assertEquals(before.next(), broker.last.generation)
    }

    @Test
    fun `late connect result after switch is closed and ignored`() = runTest {
        val m = manager()
        val gate = CompletableDeferred<Unit>()
        broker.connectGate = gate
        m.connect(pemProfile())
        advanceUntilIdle()
        val slow = broker.last
        broker.connectGate = null
        m.switchTo(pemProfile(id = "2", name = "staging"))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(slow.disconnected)
        assertEquals("2", (m.state.value as ConnectionState.Connected).profileId)
        assertEquals(broker.last, m.activeConnection)
    }

    @Test
    fun `messages from an old generation are dropped`() = runTest {
        val m = manager()
        val got = CopyOnWriteArrayList<MessageRecord>()
        m.addMessageSink { got += it }
        m.connect(pemProfile())
        advanceUntilIdle()
        val old = broker.last
        old.emit("a")
        m.switchTo(pemProfile(id = "2", name = "staging"))
        advanceUntilIdle()
        old.emit("late")
        broker.last.emit("b")
        assertEquals(listOf("a", "b"), got.map { it.topic })
        assertEquals(1, m.droppedLateMessages)
    }

    @Test
    fun `unreachable broker ends in Error, not Connecting`() = runTest {
        val m = manager()
        broker.connectResults.addLast(ConnectResult.Failed(ConnectError.Unreachable("mqtt.prod-eu.internal", 8883)))
        m.connect(pemProfile())
        advanceUntilIdle()
        assertEquals(ConnectionState.Error("1", ConnectError.Unreachable("mqtt.prod-eu.internal", 8883)), m.state.value)
        assertEquals(null, m.activeConnection)
    }

    @Test
    fun `missing certificate file ends in a TLS error`() = runTest {
        val m = manager()
        val missing = dir.resolve("gone.pem")
        m.connect(sampleProfile(identity = IdentityReference.PemFiles(missing, missing)))
        advanceUntilIdle()
        val err = assertIs<ConnectionState.Error>(m.state.value).error
        assertIs<ConnectError.Tls>(err)
    }

    @Test
    fun `certificate file that cannot be parsed ends in Error, not Connecting`() = runTest {
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val corrupt = dir.resolve("corrupt.key").apply {
            toFile().writeText("-----BEGIN PRIVATE KEY-----\n!!!not base64!!!\n-----END PRIVATE KEY-----\n")
        }
        val m = manager()
        m.connect(sampleProfile(identity = IdentityReference.PemFiles(f.cert, corrupt)).copy(trust = TrustConfig.CaFile(pki.caPem)))
        advanceUntilIdle()
        assertIs<ConnectionState.Error>(m.state.value)
    }

    @Test
    fun `rejected username password asks again with the broker reason`() = runTest {
        val m = manager()
        val p = pemProfile().copy(username = "svc")
        m.connect(p)
        advanceUntilIdle()
        broker.connectResults.addLast(
            ConnectResult.Failed(ConnectError.Refused("Bad user name or password (0x86)", credentialsRejected = true)),
        )
        m.provideSecret("1", SecretKind.USERNAME_PASSWORD, "typo".toCharArray())
        advanceUntilIdle()
        assertEquals(
            ConnectionState.SecretRequired(
                "1",
                SecretKind.USERNAME_PASSWORD,
                null,
                "The broker refused the connection: Bad user name or password (0x86).",
            ),
            m.state.value,
        )
        m.provideSecret("1", SecretKind.USERNAME_PASSWORD, "right".toCharArray())
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value)
        assertEquals("right", String(broker.receivedPassword!!))
    }

    @Test
    fun `connection lost before Connected is applied reconnects instead of showing a dead connection`() = runTest {
        val m = manager()
        broker.loseOnNextConnect = true
        m.connect(pemProfile())
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(m.state.value)
        assertEquals(2, broker.connections.size)
        assertEquals(broker.last, m.activeConnection)
    }

    @Test
    fun `connect without an answer ends in Timeout after 10 s and closes the attempt`() = runTest {
        val m = manager()
        broker.connectGate = CompletableDeferred()
        m.connect(pemProfile())
        advanceTimeBy(9_999)
        runCurrent()
        assertEquals(ConnectionState.Connecting("1"), m.state.value)
        advanceTimeBy(2)
        runCurrent()
        advanceUntilIdle()
        assertEquals(ConnectionState.Error("1", ConnectError.Timeout), m.state.value)
        assertTrue(broker.last.disconnected)
    }

    @Test
    fun `backoff doubles and caps`() {
        val b = BackoffPolicy()
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000), (1..7).map(b::delayFor))
    }
}
