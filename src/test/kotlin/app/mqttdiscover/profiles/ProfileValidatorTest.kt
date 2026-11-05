package app.mqttdiscover.profiles

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileValidatorTest {
    private val ok = sampleProfile()
    private fun errors(p: EnvironmentProfile, all: List<EnvironmentProfile> = listOf(p)) = ProfileValidator.validate(all, p)

    @Test fun `valid profile has no errors`() = assertEquals(emptyList(), errors(ok))

    @Test fun `host`() = assertEquals(FieldError("host", "Enter the broker host."), errors(ok.copy(host = "")).single())

    @Test fun `port`() = assertEquals(FieldError("port", "Enter a port from 1 to 65535."), errors(ok.copy(port = 0)).single())

    @Test fun `name`() = assertEquals(FieldError("name", "Enter a name."), errors(ok.copy(name = " ")).single())

    @Test fun `client id`() = assertEquals(FieldError("clientId", "Enter a client ID."), errors(ok.copy(clientId = "")).single())

    @Test
    fun `duplicate filter`() = assertEquals(
        FieldError("subscriptions", "plant/# is listed twice."),
        errors(ok.copy(subscriptions = List(2) { SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE) })).single(),
    )

    @Test
    fun `invalid filter`() = assertEquals(
        FieldError("subscriptions", "# must be a whole level and the last one."),
        errors(ok.copy(subscriptions = listOf(SubscriptionSpec("a/#/b", Qos.AT_MOST_ONCE)))).single(),
    )

    @Test
    fun `duplicate name`() {
        val other = ok.copy(id = "2")
        assertEquals(FieldError("name", "Another profile is already called prod-eu."), errors(other, listOf(ok, other)).single())
    }

    @Test
    fun `pem paths missing`() = assertEquals(
        FieldError("identity", "Choose a certificate and a private key."),
        errors(ok.copy(identity = IdentityReference.PemFiles(Path(""), Path("/k.pem")))).single(),
    )

    @Test
    fun `pfx path missing`() = assertEquals(
        FieldError("identity", "Choose a PKCS#12 / PFX bundle."),
        errors(ok.copy(identity = IdentityReference.Pkcs12(Path(""), null))).single(),
    )

    @Test
    fun `ca file missing`() = assertEquals(
        FieldError("trust", "Choose a CA certificate or use the operating system trust store."),
        errors(ok.copy(trust = TrustConfig.CaFile(Path("")))).single(),
    )
}
