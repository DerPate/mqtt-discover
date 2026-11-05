package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.tls.TlsMaterial
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HiveMqConnectionFactoryTest {
    private val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        init(KeyStore.getInstance("PKCS12").apply { load(null, null) }, CharArray(0))
    }
    private val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }

    private fun transport(t: Transport, s: SecurityMode, tls: TlsMaterial?) =
        HiveMqConnectionFactory.transport(sampleProfile().copy(transport = t, security = s), tls)

    @Test
    fun `plain tcp has neither tls nor websocket`() {
        val c = transport(Transport.Tcp, SecurityMode.NONE, null)
        assertFalse(c.sslConfig.isPresent)
        assertFalse(c.webSocketConfig.isPresent)
    }

    @Test
    fun `tls without client certificate has no key manager`() {
        val c = transport(Transport.Tcp, SecurityMode.TLS, TlsMaterial(null, tmf))
        assertTrue(c.sslConfig.isPresent)
        assertFalse(c.sslConfig.get().keyManagerFactory.isPresent)
        assertEquals(tmf, c.sslConfig.get().trustManagerFactory.get())
        assertFalse(c.webSocketConfig.isPresent)
    }

    @Test
    fun `mtls has a key manager`() {
        val c = transport(Transport.Tcp, SecurityMode.MTLS, TlsMaterial(kmf, null))
        assertEquals(kmf, c.sslConfig.get().keyManagerFactory.get())
    }

    @Test
    fun `websocket without security uses the profile path`() {
        val c = transport(Transport.WebSocket("/mqtt"), SecurityMode.NONE, null)
        assertFalse(c.sslConfig.isPresent)
        assertEquals("mqtt", c.webSocketConfig.get().serverPath)
    }

    @Test
    fun `secure websocket has tls and websocket`() {
        val c = transport(Transport.WebSocket("/ws/a"), SecurityMode.MTLS, TlsMaterial(kmf, tmf))
        assertTrue(c.sslConfig.isPresent)
        assertEquals("ws/a", c.webSocketConfig.get().serverPath)
    }
}
