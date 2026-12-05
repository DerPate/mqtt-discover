package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionManagerTest {
    @TempDir
    lateinit var dir: Path
    private val broker = FakeBroker()
    private val plant = SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)
    private val fleet = SubscriptionSpec("fleet/#", Qos.AT_MOST_ONCE)

    private fun profile() = TestPki(dir).let { pki ->
        val f = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        sampleProfile(identity = IdentityReference.PemFiles(f.cert, f.key)).copy(trust = TrustConfig.CaFile(pki.caPem))
    }

    private class Fixture(val connections: ConnectionManager, val subs: SubscriptionManager)

    private fun TestScope.fixture(): Fixture {
        val c = ConnectionManager(broker, TlsMaterialLoader(), SessionSecrets(), this, ioDispatcher = StandardTestDispatcher(testScheduler))
        val s = SubscriptionManager(c, backgroundScope)
        return Fixture(c, s)
    }

    private fun TestScope.settle() {
        advanceUntilIdle()
        runCurrent()
        advanceUntilIdle()
        runCurrent()
    }

    private fun SubscriptionManager.status(filter: String) = subscriptions.value.single { it.spec.filter == filter }.status

    private fun resumed() = ConnectResult.Connected(BrokerCapabilities(Qos.EXACTLY_ONCE, true, null), sessionPresent = true)

    private fun persistent() = profile().let { it.copy(options = it.options.copy(sessionExpirySeconds = 300)) }

    @Test
    fun resumedKnownSessionDoesNotResubscribeUnchangedFilters() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(persistent())
        settle()
        assertEquals(listOf(listOf(plant, fleet)), broker.last.subscribeCalls)
        val first = broker.last
        broker.connectResults.addLast(resumed())
        first.loseConnection()
        settle()
        val subscribeCallsAfterResume = broker.last.subscribeCalls
        assertTrue(broker.last !== first)
        assertEquals(emptyList(), subscribeCallsAfterResume)
        assertEquals(SubscriptionStatus.Active(Qos.AT_LEAST_ONCE), f.subs.status("plant/#"))
        assertEquals(SubscriptionStatus.Active(Qos.AT_MOST_ONCE), f.subs.status("fleet/#"))
    }

    @Test
    fun `a filter removed while reconnecting is unsubscribed when the session resumes`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(persistent())
        settle()
        broker.connectResults.addLast(resumed())
        broker.last.loseConnection()
        runCurrent() // reconnecting: the next attempt waits for its backoff delay
        f.subs.remove("fleet/#")
        settle()
        assertEquals(listOf(listOf("fleet/#")), broker.last.unsubscribeCalls)
        assertEquals(emptyList(), broker.last.subscribeCalls)
        assertEquals(listOf("plant/#"), f.subs.subscriptions.value.map { it.spec.filter })
    }

    @Test
    fun `a refused removal on resume stays visible and in effect`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(persistent())
        settle()
        broker.connectResults.addLast(resumed())
        broker.last.loseConnection()
        runCurrent()
        f.subs.remove("fleet/#")
        broker.unsubscribeResponder = { UnsubscribeOutcome.Refused(it, "Not authorized (0x87)") }
        settle()
        assertEquals(SubscriptionStatus.RemoveFailed(Qos.AT_MOST_ONCE, "Not authorized (0x87)"), f.subs.status("fleet/#"))
        assertTrue(f.subs.matchesActive("fleet/a"))
    }

    @Test
    fun `an unknown or expired session subscribes every desired filter`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        broker.connectResults.addLast(resumed())
        f.connections.connect(persistent())
        settle()
        assertEquals(listOf(listOf(plant)), broker.last.subscribeCalls, "after a restart the old inventory is unknown")
        broker.last.loseConnection()
        settle()
        assertEquals(listOf(listOf(plant)), broker.last.subscribeCalls, "the broker reported no session")
    }

    @Test
    fun `duplicate and invalid filters are refused with mockup copy`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        assertEquals("plant/# is already in the list.", f.subs.add(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)))
        assertEquals("# must be a whole level and the last one.", f.subs.add(SubscriptionSpec("a/#/b", Qos.AT_MOST_ONCE)))
        assertNull(f.subs.add(SubscriptionSpec("x", Qos.AT_MOST_ONCE)))
        assertEquals("plant/# is already in the list.", f.subs.edit("x", plant))
        assertEquals(listOf("plant/#", "x"), f.subs.subscriptions.value.map { it.spec.filter })
    }

    @Test
    fun `connect subscribes all desired filters and shows partial failure`() = runTest {
        broker.subscribeResponder =
            {
                if (it.filter ==
                    "fleet/#"
                ) {
                    SubscribeOutcome.Refused(it.filter, "Not authorized (0x87)")
                } else {
                    SubscribeOutcome.Granted(it.filter, it.qos)
                }
            }
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        assertEquals(SubscriptionStatus.NotSubscribed, f.subs.status("plant/#"))
        f.connections.connect(profile())
        settle()
        assertEquals(SubscriptionStatus.Active(Qos.AT_LEAST_ONCE), f.subs.status("plant/#"))
        assertEquals(SubscriptionStatus.Failed("Not authorized (0x87)"), f.subs.status("fleet/#"))
        assertEquals(listOf(listOf(plant, fleet)), broker.last.subscribeCalls)
        assertTrue(f.subs.matchesActive("plant/a/b"))
        assertFalse(f.subs.matchesActive("fleet/a"))
    }

    @Test
    fun `adding while connected subscribes immediately`() = runTest {
        val f = fixture()
        f.connections.connect(profile())
        settle()
        assertNull(f.subs.add(fleet))
        settle()
        assertEquals(SubscriptionStatus.Active(Qos.AT_MOST_ONCE), f.subs.status("fleet/#"))
    }

    @Test
    fun `edit is unsubscribe then subscribe and a failed subscribe stays visible`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        f.connections.connect(profile())
        settle()
        broker.subscribeResponder = { SubscribeOutcome.Refused(it.filter, "Topic filter invalid (0x8F)") }
        assertNull(f.subs.edit("plant/#", SubscriptionSpec("plant/line1/#", Qos.EXACTLY_ONCE)))
        settle()
        assertEquals(listOf(listOf("plant/#")), broker.last.unsubscribeCalls)
        assertEquals(listOf(SubscriptionSpec("plant/line1/#", Qos.EXACTLY_ONCE)), broker.last.subscribeCalls.last())
        assertEquals(
            listOf(
                SubscriptionState(
                    SubscriptionSpec("plant/line1/#", Qos.EXACTLY_ONCE),
                    SubscriptionStatus.Failed("Topic filter invalid (0x8F)"),
                ),
            ),
            f.subs.subscriptions.value,
        )
    }

    @Test
    fun `remove shows Removing then disappears`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        val gate = CompletableDeferred<Unit>()
        broker.unsubscribeGate = gate
        f.subs.remove("fleet/#")
        settle()
        assertEquals(SubscriptionStatus.Removing, f.subs.status("fleet/#"))
        gate.complete(Unit)
        settle()
        assertEquals(listOf("plant/#"), f.subs.subscriptions.value.map { it.spec.filter })
        assertEquals(listOf(listOf("fleet/#")), broker.last.unsubscribeCalls)
    }

    @Test
    fun `reconnect re-sends desired filters, ignoring session present`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        f.connections.connect(profile())
        settle()
        val first = broker.last
        first.loseConnection()
        settle()
        val second = broker.last
        assertTrue(first !== second)
        assertEquals(listOf(listOf(plant)), second.subscribeCalls)
        assertEquals(SubscriptionStatus.Active(Qos.AT_LEAST_ONCE), f.subs.status("plant/#"))
    }

    @Test
    fun `disconnect resets every status to NotSubscribed`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        f.connections.disconnect()
        settle()
        assertEquals(
            listOf(SubscriptionStatus.NotSubscribed, SubscriptionStatus.NotSubscribed),
            f.subs.subscriptions.value.map {
                it.status
            },
        )
    }

    @Test
    fun `results from a replaced connection are ignored`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        val gate = CompletableDeferred<Unit>()
        broker.subscribeGate = gate
        f.connections.connect(profile())
        settle()
        assertEquals(SubscriptionStatus.Pending, f.subs.status("plant/#"))
        f.connections.disconnect()
        settle()
        gate.complete(Unit)
        settle()
        assertEquals(SubscriptionStatus.NotSubscribed, f.subs.status("plant/#"))
    }
    private val denied = { f: String -> UnsubscribeOutcome.Refused(f, "Not authorized (0x87)") }

    @Test
    fun `a refused remove keeps the filter as still subscribed and matching`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        broker.unsubscribeResponder = denied
        f.subs.remove("fleet/#")
        settle()
        assertEquals(SubscriptionStatus.RemoveFailed(Qos.AT_MOST_ONCE, "Not authorized (0x87)"), f.subs.status("fleet/#"))
        assertTrue(f.subs.matchesActive("fleet/truck-1"))
    }

    @Test
    fun `a remove that throws keeps the filter with the error`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        f.connections.connect(profile())
        settle()
        broker.unsubscribeError = RuntimeException("Timed out waiting for UNSUBACK")
        f.subs.remove("plant/#")
        settle()
        assertEquals(SubscriptionStatus.RemoveFailed(Qos.AT_LEAST_ONCE, "Timed out waiting for UNSUBACK"), f.subs.status("plant/#"))
        assertTrue(f.subs.matchesActive("plant/a"))
    }

    @Test
    fun `a refused unsubscribe during edit keeps the old filter and never subscribes the replacement`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant))
        f.connections.connect(profile())
        settle()
        broker.unsubscribeResponder = denied
        val subscribesBefore = broker.last.subscribeCalls.size
        assertNull(f.subs.edit("plant/#", SubscriptionSpec("plant/line1/#", Qos.EXACTLY_ONCE)))
        settle()
        assertEquals(subscribesBefore, broker.last.subscribeCalls.size)
        assertEquals(
            listOf(SubscriptionState(plant, SubscriptionStatus.RemoveFailed(Qos.AT_LEAST_ONCE, "Not authorized (0x87)"))),
            f.subs.subscriptions.value,
        )
        assertTrue(f.subs.matchesActive("plant/x"))
    }

    @Test
    fun `a delayed refusal from a closed connection changes nothing`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        val gate = CompletableDeferred<Unit>()
        broker.unsubscribeGate = gate
        broker.unsubscribeResponder = denied
        f.subs.remove("fleet/#")
        settle()
        f.connections.disconnect()
        settle()
        gate.complete(Unit)
        settle()
        assertEquals(listOf(plant), f.subs.subscriptions.value.map { it.spec })
        assertEquals(SubscriptionStatus.NotSubscribed, f.subs.status("plant/#"))
    }

    @Test
    fun `a delayed refusal after the list was reloaded for another profile changes nothing`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        val gate = CompletableDeferred<Unit>()
        broker.unsubscribeGate = gate
        broker.unsubscribeResponder = denied
        f.subs.remove("fleet/#")
        settle()
        f.subs.load(listOf(fleet))
        gate.complete(Unit)
        settle()
        assertEquals(listOf(fleet), f.subs.subscriptions.value.map { it.spec })
        assertTrue(f.subs.status("fleet/#") !is SubscriptionStatus.RemoveFailed)
    }

    @Test
    fun `a still-subscribed filter ends with its connection`() = runTest {
        val f = fixture()
        f.subs.load(listOf(plant, fleet))
        f.connections.connect(profile())
        settle()
        broker.unsubscribeResponder = denied
        f.subs.remove("fleet/#")
        settle()
        f.connections.disconnect()
        settle()
        assertEquals(listOf(plant), f.subs.subscriptions.value.map { it.spec })
    }

    @Test
    fun `defaults saved while connected reach the broker at the next explicit connect`() = runTest {
        val f = fixture()
        val session = app.mqttdiscover.ui.ProfileSessionController(f.subs::load)
        val p = profile().copy(subscriptions = listOf(SubscriptionSpec("old/#", Qos.AT_LEAST_ONCE)))
        val saved = p.copy(subscriptions = listOf(SubscriptionSpec("new/#", Qos.AT_LEAST_ONCE)))
        f.subs.load(p.subscriptions)
        f.connections.connect(p)
        settle()
        session.onSaved(p, saved, idle = false)
        settle()
        assertEquals(listOf(listOf(SubscriptionSpec("old/#", Qos.AT_LEAST_ONCE))), broker.last.subscribeCalls)
        f.connections.disconnect()
        settle()
        session.beforeExplicitConnect(saved)
        f.connections.connect(saved)
        settle()
        assertEquals(listOf(listOf(SubscriptionSpec("new/#", Qos.AT_LEAST_ONCE))), broker.last.subscribeCalls)
        assertEquals(listOf("new/#"), f.subs.subscriptions.value.map { it.spec.filter })
    }
}
