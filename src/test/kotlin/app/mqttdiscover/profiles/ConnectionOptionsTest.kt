package app.mqttdiscover.profiles

import app.mqttdiscover.mqtt.ConnectionAttemptMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionOptionsTest {
    @Test
    fun `all wire and recovery intervals enforce their boundaries`() {
        val defaults = ConnectionOptions()
        fun valid(options: ConnectionOptions) = ProfileValidator.validate(emptyList(), sampleProfile().copy(options = options)).isEmpty()
        assertTrue(valid(defaults))
        assertTrue(
            valid(
                defaults.copy(
                    keepAliveSeconds = 0,
                    connectTimeoutSeconds = 1,
                    reconnectAttempts = 1,
                    initialDelaySeconds = 1,
                    maxDelaySeconds = 1,
                ),
            ),
        )
        assertTrue(
            valid(
                defaults.copy(
                    keepAliveSeconds = 65535,
                    connectTimeoutSeconds = 300,
                    reconnectAttempts = 100,
                    initialDelaySeconds = 300,
                    maxDelaySeconds = 300,
                    sessionExpirySeconds = 4294967295L,
                ),
            ),
        )
        listOf(
            defaults.copy(keepAliveSeconds = -1), defaults.copy(keepAliveSeconds = 65536), defaults.copy(connectTimeoutSeconds = 0),
            defaults.copy(connectTimeoutSeconds = 301), defaults.copy(reconnectAttempts = 0), defaults.copy(reconnectAttempts = 101),
            defaults.copy(initialDelaySeconds = 0), defaults.copy(initialDelaySeconds = 301), defaults.copy(maxDelaySeconds = 0),
            defaults.copy(maxDelaySeconds = 301), defaults.copy(initialDelaySeconds = 3, maxDelaySeconds = 2),
            defaults.copy(sessionExpirySeconds = -1), defaults.copy(sessionExpirySeconds = 4294967296L),
        ).forEach {
            assertFalse(valid(it), it.toString())
        }
    }

    @Test
    fun `recovery resumes a persistent MQTT 5 session after an explicit fresh start`() {
        val defaults = ConnectionOptions()
        assertEquals(ConnectionOptions(30, 10, true, 10, 1, 30, true, true, 0), defaults)
        assertTrue(defaults.cleanStartFor(ConnectionAttemptMode.RECOVERY))
        val persistent = defaults.copy(sessionExpirySeconds = 9)
        assertTrue(persistent.cleanStartFor(ConnectionAttemptMode.EXPLICIT))
        assertFalse(persistent.cleanStartFor(ConnectionAttemptMode.RECOVERY))
        assertFalse(persistent.copy(cleanStart = false).cleanStartFor(ConnectionAttemptMode.EXPLICIT))
    }
}
