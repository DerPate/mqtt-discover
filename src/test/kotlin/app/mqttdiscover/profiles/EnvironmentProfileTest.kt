package app.mqttdiscover.profiles

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EnvironmentProfileTest {
    private val mtls = sampleProfile()

    @Test
    fun `normalized drops trust and identity without security`() {
        val p = mtls.copy(security = SecurityMode.NONE).normalized()
        assertNull(p.trust)
        assertNull(p.identity)
    }

    @Test
    fun `normalized keeps only trust for tls`() {
        val p = mtls.copy(security = SecurityMode.TLS).normalized()
        assertEquals(mtls.trust, p.trust)
        assertNull(p.identity)
    }

    @Test
    fun `normalized keeps trust and identity for mtls`() {
        assertEquals(mtls, mtls.normalized())
    }

    @Test
    fun `default port follows transport and security`() {
        assertEquals(1883, defaultPort(Transport.Tcp, SecurityMode.NONE))
        assertEquals(8883, defaultPort(Transport.Tcp, SecurityMode.TLS))
        assertEquals(8883, defaultPort(Transport.Tcp, SecurityMode.MTLS))
        assertEquals(8080, defaultPort(Transport.WebSocket(), SecurityMode.NONE))
        assertEquals(8443, defaultPort(Transport.WebSocket(), SecurityMode.TLS))
        assertEquals(8443, defaultPort(Transport.WebSocket(), SecurityMode.MTLS))
        assertEquals(setOf(1883, 8883, 8080, 8443), DEFAULT_PORTS)
        assertEquals("/mqtt", Transport.WebSocket().path)
    }
}
