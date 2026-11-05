package app.mqttdiscover.profiles

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostLocalityTest {
    @Test
    fun `loopback names and addresses are local`() {
        listOf("localhost", "LOCALHOST", "127.0.0.1", "127.0.1.1", "::1", "[::1]", " localhost ").forEach {
            assertTrue(isLocalHost(it), it)
        }
    }

    @Test
    fun `other hosts are not local`() {
        listOf("192.168.1.5", "broker.local", "localhost.example.com", "127.0.0.1.nip.io", "").forEach {
            assertFalse(isLocalHost(it), it)
        }
    }
}
