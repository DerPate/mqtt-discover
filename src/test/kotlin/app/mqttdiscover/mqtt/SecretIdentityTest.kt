package app.mqttdiscover.mqtt

import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.sampleProfile
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SecretIdentityTest {
    @Test
    fun `endpoint username transport and key references version the cache, renaming does not`() {
        val p = sampleProfile().copy(username = "user")
        val key = SecretIdentity.of(p)
        assertEquals(key, SecretIdentity.of(p.copy(name = "Display name")))
        listOf(
            p.copy(host = "other"),
            p.copy(port = 1884),
            p.copy(username = "someone"),
            p.copy(transport = Transport.WebSocket("/other")),
            p.copy(identity = IdentityReference.Pkcs12(Path("other.p12"), null)),
        ).forEach { assertNotEquals(key, SecretIdentity.of(it)) }
        val cache = SessionSecrets()
        val userInput = "auth".toCharArray()
        cache.put(key, SecretKind.USERNAME_PASSWORD, userInput)
        userInput.fill('x')
        val owned = cache.get(key, SecretKind.USERNAME_PASSWORD)
        cache.retainProfiles(listOf(p.copy(host = "new")))
        assertNull(cache.get(key, SecretKind.USERNAME_PASSWORD))
        assertContentEquals("auth".toCharArray(), owned)
    }
}
