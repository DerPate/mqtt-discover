package app.mqttdiscover.workspace

import app.mqttdiscover.mqtt.ConnectError
import app.mqttdiscover.mqtt.ConnectResult
import app.mqttdiscover.mqtt.ConnectionManager
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SessionSecrets
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.tls.TlsMaterialLoader
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceIdentityGateTest {
    private val broker = FakeBroker()
    private val reservations = ClientIdentityReservations()
    private val names = mapOf(WorkspaceId("a") to "Plant", WorkspaceId("b") to "Plant copy")
    private val plant = sampleProfile(
        id = "p1",
        name = "Plant",
    ).copy(security = SecurityMode.NONE, host = "Broker.Test", clientId = "collector")
    private val copy = plant.copy(id = "p2", name = "Plant copy", host = "broker.test.")

    private fun TestScope.manager(id: String) = ConnectionManager(
        broker,
        TlsMaterialLoader(),
        SessionSecrets(),
        this,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        identity = WorkspaceIdentityGate(reservations, WorkspaceId(id), names::get),
    )

    private fun refused(m: ConnectionManager) = assertIs<ConnectError.ClientIdInUse>(assertIs<ConnectionState.Error>(m.state.value).error)

    @Test
    fun `the client identity is held while connected, recovering or asking for a password and released when it ends`() = runTest {
        val a = manager("a")
        val b = manager("b")
        a.connect(plant)
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(a.state.value)

        b.connect(copy)
        advanceUntilIdle()
        assertEquals(
            "Plant is already connected to broker.test:8883 with client ID collector. " +
                "Give this profile a different client ID, or disconnect Plant first.",
            refused(b).message,
        )
        assertEquals(1, broker.connections.size, "the refused workspace never reached the broker")

        broker.last.loseConnection()
        runCurrent()
        assertIs<ConnectionState.Reconnecting>(a.state.value)
        b.connect(copy)
        runCurrent()
        refused(b)
        advanceUntilIdle()

        a.disconnect()
        advanceUntilIdle()
        b.connect(copy)
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(b.state.value)
        b.disconnect()
        advanceUntilIdle()

        a.connect(plant.copy(username = "operator"))
        advanceUntilIdle()
        assertIs<ConnectionState.SecretRequired>(a.state.value)
        b.connect(copy)
        advanceUntilIdle()
        refused(b)
        a.cancelSecretPrompt()
        advanceUntilIdle()

        broker.connectResults.addLast(ConnectResult.Failed(ConnectError.Refused("Not authorized (0x87)")))
        a.connect(plant)
        advanceUntilIdle()
        assertIs<ConnectionState.Error>(a.state.value)
        b.connect(copy)
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(b.state.value, "a terminal failure releases the identity")
    }

    @Test
    fun `connecting again in the same workspace keeps its identity`() = runTest {
        val a = manager("a")
        a.connect(plant)
        advanceUntilIdle()
        a.connect(plant)
        advanceUntilIdle()
        assertIs<ConnectionState.Connected>(a.state.value)
        assertEquals(WorkspaceId("a"), reservations.owner(BrokerClientKey.of(plant.host, plant.port, plant.clientId)))
        a.disconnect()
        advanceUntilIdle()
        assertEquals(null, reservations.owner(BrokerClientKey.of(plant.host, plant.port, plant.clientId)))
    }
}
