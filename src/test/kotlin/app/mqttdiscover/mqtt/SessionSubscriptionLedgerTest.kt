package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SessionSubscriptionLedgerTest {
    private val plant = SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)
    private val fleet = SubscriptionSpec("fleet/#", Qos.AT_MOST_ONCE)
    private val shed = SubscriptionSpec("shed/#", Qos.EXACTLY_ONCE)
    private val key = SessionKey.of("Broker.Example", 1883, "client-a")

    @Test
    fun `no broker session subscribes everything and forgets earlier grants`() {
        val ledger = SessionSubscriptionLedger()
        ledger.granted(key, plant, Qos.AT_LEAST_ONCE)
        val delta = reconcile(listOf(plant, fleet), sessionPresent = false, ledger.knowledge(key))
        assertEquals(SubscriptionDelta(listOf(plant, fleet), emptyList(), emptyList()), delta)
        ledger.startFresh(key)
        assertEquals(SubscriptionKnowledge.Known(emptyMap()), ledger.knowledge(key))
    }

    @Test
    fun `a resumed known session keeps unchanged grants and applies only the differences`() {
        val ledger = SessionSubscriptionLedger()
        ledger.granted(key, plant, Qos.AT_LEAST_ONCE)
        ledger.granted(key, fleet, Qos.AT_MOST_ONCE)
        ledger.granted(key, shed, Qos.AT_LEAST_ONCE)
        val changedFleet = fleet.copy(qos = Qos.EXACTLY_ONCE)
        val delta = reconcile(listOf(plant, changedFleet), sessionPresent = true, ledger.knowledge(key))
        assertEquals(listOf(Grant(plant, Qos.AT_LEAST_ONCE)), delta.unchanged)
        assertEquals(listOf(changedFleet), delta.subscribe)
        assertEquals(listOf("shed/#"), delta.unsubscribe, "a grant no longer wanted is a pending removal")
    }

    @Test
    fun `an unknown resumed session subscribes the desired filters and claims no removal`() {
        val knowledge = SessionSubscriptionLedger().knowledge(key)
        assertIs<SubscriptionKnowledge.Unknown>(knowledge)
        assertEquals(SubscriptionDelta(listOf(plant), emptyList(), emptyList()), reconcile(listOf(plant), true, knowledge))
    }

    @Test
    fun `knowledge is per broker endpoint and client id, with a case-insensitive host`() {
        val ledger = SessionSubscriptionLedger()
        ledger.granted(key, plant, Qos.AT_LEAST_ONCE)
        assertIs<SubscriptionKnowledge.Known>(ledger.knowledge(SessionKey.of("broker.example", 1883, "client-a")))
        assertIs<SubscriptionKnowledge.Unknown>(ledger.knowledge(SessionKey.of("broker.example", 1883, "Client-A")))
        assertIs<SubscriptionKnowledge.Unknown>(ledger.knowledge(SessionKey.of("broker.example", 8883, "client-a")))
        ledger.removed(key, "plant/#")
        assertEquals(SubscriptionKnowledge.Known(emptyMap()), ledger.knowledge(key))
    }
}
