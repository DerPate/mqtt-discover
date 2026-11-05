package app.mqttdiscover.ui.connection

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.ui.theme.Tokens
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionLabelsTest {
    private val connected = ConnectionState.Connected("1", MqttVersion.V5, BrokerCapabilities(null, null, null))
    private fun plain(host: String) = sampleProfile().copy(host = host, security = SecurityMode.NONE, trust = null, identity = null)

    @Test
    fun `unencrypted connection to a remote host is amber`() =
        assertEquals(Tokens.warn to "Connected (unencrypted)", stateLabel(connected, plain("192.168.1.5")))

    @Test
    fun `unencrypted local and encrypted remote connections are green`() {
        listOf(plain("localhost"), plain("[::1]"), sampleProfile().copy(host = "192.168.1.5", security = SecurityMode.TLS)).forEach {
            assertEquals(Tokens.ok to "Connected", stateLabel(connected, it), it.host)
        }
    }

    @Test
    fun `other states ignore the profile`() =
        assertEquals(Tokens.faint to "Disconnected", stateLabel(ConnectionState.Disconnected, plain("192.168.1.5")))

    @Test
    fun `security chip per mode`() {
        assertEquals("No TLS", securityLabel(plain("h")))
        assertEquals(
            "TLS · system trust",
            securityLabel(sampleProfile().copy(security = SecurityMode.TLS, trust = TrustConfig.SystemStore)),
        )
        assertEquals(
            "TLS · root.pem",
            securityLabel(sampleProfile().copy(security = SecurityMode.TLS, trust = TrustConfig.CaFile(Path("/c/root.pem")))),
        )
        assertEquals("mTLS · prod-eu-client.pfx (alias explorer)", securityLabel(sampleProfile()))
    }

    @Test
    fun `address per transport`() {
        val p = sampleProfile().copy(host = "h")
        assertEquals("h:1883", addressLabel(p.copy(port = 1883)))
        assertEquals("ws://h:8080/mqtt", addressLabel(plain("h").copy(port = 8080, transport = Transport.WebSocket())))
        assertEquals("wss://h:8443/mqtt", addressLabel(p.copy(port = 8443, transport = Transport.WebSocket(), security = SecurityMode.TLS)))
    }
}
