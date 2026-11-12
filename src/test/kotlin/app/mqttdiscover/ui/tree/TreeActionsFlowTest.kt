package app.mqttdiscover.ui.tree

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.mqtt.BackoffPolicy
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.RetainedClearService
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TreeActionsFlowTest {
    @TempDir
    lateinit var dir: Path
    private val pki by lazy { TestPki(dir) }
    private val broker = FakeBroker()
    private val names = mapOf("1" to "prod-eu", "2" to "staging")

    private fun profile(id: String): EnvironmentProfile {
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        return sampleProfile(id = id, name = names.getValue(id), identity = IdentityReference.PemFiles(f.cert, f.key))
            .copy(trust = TrustConfig.CaFile(pki.caPem))
    }

    private class Rig(val manager: ConnectionManager, val actions: TreeActions, val notices: MutableList<String>, val ingress: IngressQueue)

    private fun TestScope.rig(): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val limits = RuntimeLimits()
        val ingress = IngressQueue(limits)
        val owner = StateOwner(limits, ingress, d).also { it.start(backgroundScope) }
        val m = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, BackoffPolicy(), ioDispatcher = d)
        val clear = RetainedClearService(m, this, DraftFactory(limits), { names[it] }, dispatcher = d)
        val notices = mutableListOf<String>()
        m.connect(profile("1"))
        advanceUntilIdle()
        return Rig(m, TreeActions(owner, clear, this) { notices += it }, notices, ingress)
    }

    @Test
    fun `menu reports an empty scope so the entries can be disabled`() = runTest {
        val r = rig()
        r.actions.openMenu(setOf("nothing/here"))
        advanceUntilIdle()
        assertEquals(0, r.actions.menuTopics)
    }

    @Test
    fun `copy with an empty scope leaves the clipboard alone`() = runTest {
        val r = rig()
        r.actions.copyLatest(setOf("nothing/here"))
        advanceUntilIdle()
        assertEquals(listOf("No topics with messages to copy."), r.notices)
    }

    @Test
    fun `confirm after the connection changed says nothing was sent`() = runTest {
        val r = rig()
        r.ingress.offer(rec("a/b"))
        advanceUntilIdle()
        r.actions.clearRetained(setOf("a"))
        advanceUntilIdle()
        assertNotNull(r.actions.dialog)
        r.manager.switchTo(profile("2"))
        advanceUntilIdle()
        r.actions.confirm()
        assertNull(r.actions.dialog)
        assertEquals(listOf("The connection changed. Nothing was sent."), r.notices)
        assertTrue(broker.connections.all { it.published.isEmpty() })
    }
}
