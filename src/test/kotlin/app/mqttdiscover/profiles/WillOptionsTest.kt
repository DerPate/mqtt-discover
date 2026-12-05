package app.mqttdiscover.profiles

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.payload.PayloadEncoding
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WillOptionsTest {
    @TempDir
    lateinit var dir: Path

    private val will =
        WillOptions(enabled = true, topic = "plant/press/status", payload = "offline", qos = Qos.AT_LEAST_ONCE, retain = true)

    private fun errors(w: WillOptions, version: MqttVersion = MqttVersion.V5) =
        ProfileValidator.validate(emptyList(), sampleProfile().copy(version = version, will = w)).filter {
            it.field == "will"
        }.map { it.message }

    @Test
    fun mqtt3RejectsMqtt5WillDelayWithoutDroppingItSilently() {
        val withDelay = will.copy(properties = WillProperties(delaySeconds = 5))
        assertEquals(
            listOf("Remove the MQTT 5 Will properties and delay, or switch back to MQTT 5."),
            errors(withDelay, MqttVersion.V3_1_1),
        )
        assertEquals(5L, withDelay.properties.delaySeconds, "the setting stays until the user removes it")
        val e = kotlin.runCatching { withDelay.toWill(MqttVersion.V3_1_1) }.exceptionOrNull()
        assertIs<IllegalArgumentException>(e)
        assertEquals(emptyList(), errors(withDelay))
    }

    @Test
    fun `a disabled Will sends no Will and an enabled empty one sends zero bytes`() {
        assertNull(WillOptions().toWill(MqttVersion.V5))
        assertNull(will.copy(enabled = false, topic = "").toWill(MqttVersion.V5))
        assertEquals(emptyList(), errors(will.copy(enabled = false, topic = "a/+")))
        val empty = will.copy(payload = "").toWill(MqttVersion.V5)!!
        assertEquals(0, empty.request.payload.size)
        assertEquals(Qos.AT_LEAST_ONCE, empty.request.qos)
        assertTrue(empty.request.retain)
    }

    @Test
    fun `topics are checked and binary bytes are kept`() {
        for (topic in listOf("", "a/+", "a/#", "a\u0000b")) {
            assertEquals(listOf("Enter a Will topic without wildcards."), errors(will.copy(topic = topic)), topic)
        }
        val binary = will.copy(payload = "00 ff 7f", encoding = PayloadEncoding.HEX).toWill(MqttVersion.V3_1_1)!!
        assertContentEquals(byteArrayOf(0, -1, 127), binary.request.payload.copyBytes())
        assertEquals(
            listOf("Will: Enter complete pairs of hexadecimal digits."),
            errors(will.copy(payload = "0", encoding = PayloadEncoding.HEX)),
        )
    }

    @Test
    fun `MQTT 5 intervals are unsigned 32-bit and the properties reach the request`() {
        val message = "Will delay and message expiry must be unsigned 32-bit intervals."
        for (bad in listOf(-1L, 4_294_967_296L)) {
            assertEquals(listOf(message), errors(will.copy(properties = WillProperties(delaySeconds = bad))))
            assertEquals(listOf(message), errors(will.copy(properties = WillProperties(messageExpirySeconds = bad))))
        }
        val props = WillProperties(
            delaySeconds = 4_294_967_295L,
            messageExpirySeconds = 0,
            contentType = "text/plain",
            payloadFormat = PayloadFormat.UTF_8,
            responseTopic = "plant/replies",
            correlationBase64 = "AP8=",
            userProperties = listOf(UserProperty("k", "2"), UserProperty("k", "1")),
        )
        assertEquals(emptyList(), errors(will.copy(properties = props)))
        val w = will.copy(properties = props).toWill(MqttVersion.V5)!!
        assertEquals(4_294_967_295L, w.delaySeconds)
        val p = w.request.properties!!
        assertEquals(0L, p.messageExpirySeconds)
        assertEquals("text/plain", p.contentType)
        assertEquals(PayloadFormat.UTF_8, p.payloadFormat)
        assertEquals("plant/replies", p.responseTopic)
        assertContentEquals(byteArrayOf(0, -1), p.correlationData!!.copyBytes())
        assertEquals(props.userProperties, p.userProperties)
        assertEquals(
            listOf("Enter a Will response topic without wildcards."),
            errors(will.copy(properties = props.copy(responseTopic = "a/#"))),
        )
        assertEquals(listOf("Will correlation data must be Base64."), errors(will.copy(properties = props.copy(correlationBase64 = "**"))))
    }

    @Test
    fun `the Will is saved with the profile`() {
        val store = ProfileStore(dir.resolve("profiles.json"))
        val p = sampleProfile().copy(will = will.copy(properties = WillProperties(delaySeconds = 9)))
        store.save(ProfilesDocument(profiles = listOf(p), lastActiveProfileId = p.id))
        assertEquals(p.will, assertIs<ProfileLoadResult.Loaded>(store.load()).doc.profiles.single().will)
    }
}
