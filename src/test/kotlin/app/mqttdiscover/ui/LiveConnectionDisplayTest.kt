package app.mqttdiscover.ui

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectError
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.LiveConnectionInfo
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.sampleProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveConnectionDisplayTest {
    private val a = sampleProfile()
    private val caps = BrokerCapabilities(null, null, null)
    private val connectedToA = ConnectionState.Connected(a.id, a.version, caps, live = LiveConnectionInfo.of(a, a.version))

    /** The same profile, saved with different broker settings while connected. */
    private val editedToB = a.copy(
        name = "renamed",
        host = "b.example",
        port = 1883,
        version = MqttVersion.V3_1_1,
        transport = Transport.WebSocket(),
        security = SecurityMode.NONE,
    )

    @Test
    fun `while connected the publish target describes the established connection`() {
        val t = publishTarget(editedToB, connectedToA)!!
        assertEquals(a.host, t.host)
        assertEquals(a.name, t.profileName)
        assertEquals(a.version, t.version)
        assertTrue(t.connected)
    }

    @Test
    fun `after reconnect the publish target describes the edited profile`() {
        val reconnected = ConnectionState.Connected(
            a.id,
            editedToB.version,
            caps,
            live = LiveConnectionInfo.of(editedToB, editedToB.version),
        )
        val t = publishTarget(editedToB, reconnected)!!
        assertEquals("b.example", t.host)
        assertEquals("renamed", t.profileName)
        assertEquals(MqttVersion.V3_1_1, t.version)
    }

    @Test
    fun `a failed reconnect never claims the edited endpoint is connected`() {
        val t = publishTarget(editedToB, ConnectionState.Error(a.id, ConnectError.Timeout))!!
        assertFalse(t.connected)
        assertEquals("b.example", t.host)
    }

    @Test
    fun `a connection of another profile is not this profile's target`() {
        val other = a.copy(id = "2", name = "staging")
        assertFalse(publishTarget(other, connectedToA)!!.connected)
    }

    @Test
    fun `the snapshot carries no secrets or username`() {
        val info = LiveConnectionInfo.of(a.copy(username = "svc-user"), a.version)
        assertFalse(info.toString().contains("svc-user"))
    }
}
