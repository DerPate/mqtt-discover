package app.mqttdiscover.publisher

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.MqttVersion.V5
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.PayloadEncoding.JSON
import app.mqttdiscover.payload.PayloadEncoding.TEXT
import app.mqttdiscover.publisher.DraftField.CONTENT_TYPE
import app.mqttdiscover.publisher.DraftField.CORRELATION
import app.mqttdiscover.publisher.DraftField.EXPIRY
import app.mqttdiscover.publisher.DraftField.PAYLOAD
import app.mqttdiscover.publisher.DraftField.QOS
import app.mqttdiscover.publisher.DraftField.RESPONSE_TOPIC
import app.mqttdiscover.publisher.DraftField.RETAIN
import app.mqttdiscover.publisher.DraftField.SIZE
import app.mqttdiscover.publisher.DraftField.TOPIC
import app.mqttdiscover.publisher.DraftField.USER_PROPERTY
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import app.mqttdiscover.core.MqttVersion.V3_1_1 as V3

class DraftValidatorTest {

    private fun draft(
        text: String = """{"a":1}""",
        format: TextFormat = JSON,
        topic: String = "t/1",
        qos: Qos = Qos.AT_LEAST_ONCE,
        retain: Boolean = false,
        props: DraftProperties = DraftProperties(),
    ) = PublisherDraft(1, "prod", topic, DraftPayload.Text(text, format), qos, retain, props)

    private fun v(d: PublisherDraft, version: MqttVersion = V5, caps: BrokerCapabilities? = null) =
        DraftValidator.validate(d, version, caps)

    private fun withExpiry(s: String) = draft(props = DraftProperties(expiryEnabled = true, expiryText = s))

    @Test
    fun `deep but valid json passes the JSON check`() {
        assertTrue(v(draft(text = "[".repeat(5_000) + "]".repeat(5_000))).isEmpty())
    }

    @Test
    fun `empty payload is 0 bytes and skips JSON check`() {
        assertEquals(0, DraftValidator.encodedPayloadBytes(draft(text = "", format = JSON)))
        assertTrue(DraftValidator.validate(draft(text = "", format = JSON), V5, null).isEmpty())
        assertEquals(0, DraftValidator.toRequest(draft(text = ""), V5).payload.size)
        assertEquals(6, DraftValidator.encodedPayloadBytes(draft(text = "äöü")))
    }

    @Test
    fun `invalid JSON message`() {
        assertEquals(
            "Payload isn’t valid JSON. Fix it, or switch the format to Text to send it as is.",
            v(draft(text = "{", format = JSON))[PAYLOAD],
        )
        assertTrue(v(draft(text = "{", format = TEXT)).isEmpty())
    }

    @Test
    fun `binary editors send decoded bytes and whitespace alone can clear a retained message`() {
        val binary = draft(text = "AP9/", format = TextFormat.BASE64)
        assertTrue(v(binary).isEmpty())
        assertEquals(3, DraftValidator.encodedPayloadBytes(binary))
        assertContentEquals(byteArrayOf(0, -1, 127), DraftValidator.toRequest(binary, V5).payload.copyBytes())
        val clear = draft(text = " \n ", format = TextFormat.HEX, retain = true)
        val request = DraftValidator.toRequest(clear, V5)
        assertEquals(0, request.payload.size)
        assertTrue(request.retain)
    }

    @Test
    fun `topic messages come from TopicNames`() {
        assertEquals("Enter a topic.", v(draft(topic = ""))[TOPIC])
        assertEquals("Wildcards (+ and #) can’t be used in a publish topic.", v(draft(topic = "a/#"))[TOPIC])
    }

    @Test
    fun `expiry range`() {
        assertEquals("Enter whole seconds (0 to 4,294,967,295).", v(withExpiry("4294967296"))[EXPIRY])
        assertEquals("Enter whole seconds (0 to 4,294,967,295).", v(withExpiry("-1"))[EXPIRY])
        assertEquals("Enter whole seconds (0 to 4,294,967,295).", v(withExpiry(""))[EXPIRY])
        assertEquals("Enter whole seconds (0 to 4,294,967,295).", v(withExpiry("1.5"))[EXPIRY])
        assertTrue(v(withExpiry("0")).isEmpty())
        assertTrue(v(withExpiry("4294967295")).isEmpty())
        assertTrue(v(draft(props = DraftProperties(expiryEnabled = false, expiryText = "x"))).isEmpty())
    }

    @Test
    fun `response topic and base64`() {
        assertEquals("A response topic can’t contain wildcards.", v(draft(props = DraftProperties(responseTopic = "r/+")))[RESPONSE_TOPIC])
        assertTrue(v(draft(props = DraftProperties(responseTopic = "r/1"))).isEmpty())
        assertEquals(
            "Not valid Base64.",
            v(draft(props = DraftProperties(correlationText = "@@", correlationEncoding = CorrelationEncoding.BASE64)))[CORRELATION],
        )
        assertTrue(v(draft(props = DraftProperties(correlationText = "AP8Q", correlationEncoding = CorrelationEncoding.BASE64))).isEmpty())
    }

    @Test
    fun `broker capabilities`() {
        val caps = BrokerCapabilities(maximumQos = Qos.AT_LEAST_ONCE, retainAvailable = false, maximumPacketSize = 1_000)
        val errs = v(draft(text = "x".repeat(2_000), format = TEXT, qos = Qos.EXACTLY_ONCE, retain = true), caps = caps)
        assertEquals("This broker accepts QoS up to 1.", errs[QOS])
        assertEquals("This broker doesn’t support retained messages.", errs[RETAIN])
        assertEquals("The message is 2,067 bytes; the broker accepts up to 1,000.", errs[SIZE])
        assertTrue(v(draft(), caps = BrokerCapabilities(null, null, null)).isEmpty())
    }

    @Test
    fun `utf8 string limit`() {
        assertEquals(
            "Too long: 65,536 bytes, the limit is 65,535.",
            v(draft(props = DraftProperties(contentType = "c".repeat(65_536))))[CONTENT_TYPE],
        )
        assertEquals("Can’t contain the null character (U+0000).", v(draft(props = DraftProperties(contentType = "a\u0000")))[CONTENT_TYPE])
        assertEquals(
            "Too long: 65,536 bytes, the limit is 65,535.",
            v(draft(props = DraftProperties(userProperties = listOf(UserProperty("k", "v".repeat(65_536))))))[USER_PROPERTY],
        )
        assertEquals(
            "Too long: 65,536 bytes, the limit is 65,535.",
            v(draft(props = DraftProperties(correlationText = "c".repeat(65_536))))[CORRELATION],
        )
    }

    @Test
    fun `request keeps omitted vs zero and property order`() {
        fun req(p: DraftProperties) = DraftValidator.toRequest(draft(props = p), V5).properties!!
        assertNull(req(DraftProperties()).messageExpirySeconds)
        assertEquals(0L, req(DraftProperties(expiryEnabled = true, expiryText = "0")).messageExpirySeconds)
        assertEquals(4_294_967_295L, req(DraftProperties(expiryEnabled = true, expiryText = "4294967295")).messageExpirySeconds)
        assertNull(req(DraftProperties(payloadFormat = PayloadFormatChoice.OMITTED)).payloadFormat)
        assertEquals(PayloadFormat.UNSPECIFIED, req(DraftProperties(payloadFormat = PayloadFormatChoice.UNSPECIFIED)).payloadFormat)
        assertEquals(PayloadFormat.UTF_8, req(DraftProperties(payloadFormat = PayloadFormatChoice.UTF_8)).payloadFormat)
        val ups = listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3"))
        assertEquals(ups, req(DraftProperties(userProperties = ups)).userProperties)
        assertContentEquals(
            byteArrayOf(0x00, 0xFF.toByte(), 0x10),
            req(DraftProperties(correlationText = "AP8Q", correlationEncoding = CorrelationEncoding.BASE64)).correlationData!!.copyBytes(),
        )
        assertContentEquals("id-1".encodeToByteArray(), req(DraftProperties(correlationText = "id-1")).correlationData!!.copyBytes())
        val empty = req(DraftProperties())
        assertNull(empty.contentType)
        assertNull(empty.responseTopic)
        assertNull(empty.correlationData)
        assertEquals("application/json", req(DraftProperties(contentType = "application/json")).contentType)
    }

    @Test
    fun `mqtt 3 request has no properties`() {
        assertNull(DraftValidator.toRequest(draft(), V3).properties)
        assertTrue(v(draft(props = DraftProperties(expiryEnabled = false, expiryText = "zzz")), V3).isEmpty())
        assertTrue(v(draft(props = DraftProperties(expiryEnabled = true, expiryText = "5")), V3).containsKey(USER_PROPERTY))
    }

    @Test
    fun `mqtt 3 refuses to drop properties silently`() {
        assertEquals(
            "MQTT 5 properties can’t be sent on an MQTT 3.1.1 connection. Remove them to send.",
            v(draft(props = DraftProperties(userProperties = listOf(UserProperty("a", "1")))), V3)[USER_PROPERTY],
        )
    }

    @Test
    fun `original payload is sent byte-exact`() {
        val p = Payload.takeOwnership(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte()))
        val d =
            PublisherDraft(1, "prod", "t", DraftPayload.Original(p, OriginalReason.NOT_UTF8), Qos.AT_MOST_ONCE, false, DraftProperties())
        assertTrue(DraftValidator.validate(d, V5, null).isEmpty())
        assertEquals(3, DraftValidator.encodedPayloadBytes(d))
        assertSame(p, DraftValidator.toRequest(d, V5).payload)
    }
}
