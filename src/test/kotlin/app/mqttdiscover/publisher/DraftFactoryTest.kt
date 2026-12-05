package app.mqttdiscover.publisher

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PayloadFormat
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DraftFactoryTest {
    private val factory = DraftFactory(RuntimeLimits(editLimitBytes = 1_000))

    private fun record(
        payload: ByteArray? = """{"t":1}""".encodeToByteArray(),
        props: PublishProperties? = PublishProperties(),
        retain: Boolean = true,
        qos: Qos = Qos.EXACTLY_ONCE,
    ) = MessageRecord(
        1,
        Generation(
            1,
        ),
        "plant/temp", Instant.EPOCH, 0, payload?.let(Payload::takeOwnership), payload?.size ?: 5, qos, retain, props,
    )

    @Test
    fun `copy keeps topic qos props and turns retain off`() {
        val d = factory.copyFrom(
            record(
                props = PublishProperties(
                    contentType = "application/json",
                    payloadFormat = PayloadFormat.UNSPECIFIED,
                    responseTopic = "r/1",
                ),
            ),
            "prod",
        )
        assertEquals("plant/temp", d.topic)
        assertEquals(Qos.EXACTLY_ONCE, d.qos)
        assertEquals(false, d.retain)
        assertEquals("prod", d.profileId)
        assertEquals("application/json", d.properties.contentType)
        assertEquals(PayloadFormatChoice.UNSPECIFIED, d.properties.payloadFormat)
        assertEquals("r/1", d.properties.responseTopic)
        assertEquals(PayloadFormatChoice.OMITTED, factory.copyFrom(record(), "prod").properties.payloadFormat)
        assertEquals(DraftProperties(), factory.copyFrom(record(props = null), "prod").properties)
    }

    @Test
    fun `copy keeps duplicate user properties in order`() {
        val ups = listOf(UserProperty("a", "1"), UserProperty("a", "2"), UserProperty("b", "3"))
        assertEquals(ups, factory.copyFrom(record(props = PublishProperties(userProperties = ups)), "prod").properties.userProperties)
    }

    @Test
    fun `copy keeps correlation bytes exactly, as UTF-8 when valid else Base64`() {
        val utf8 = factory.copyFrom(record(props = PublishProperties(correlationData = Payload.utf8("req-ä"))), "prod").properties
        assertEquals("req-ä", utf8.correlationText)
        assertEquals(CorrelationEncoding.UTF8, utf8.correlationEncoding)
        val bin = factory.copyFrom(
            record(props = PublishProperties(correlationData = Payload.takeOwnership(byteArrayOf(0x00, 0xFF.toByte(), 0x10)))),
            "prod",
        )
        assertEquals("AP8Q", bin.properties.correlationText)
        assertEquals(CorrelationEncoding.BASE64, bin.properties.correlationEncoding)
        assertContentEquals(
            byteArrayOf(0x00, 0xFF.toByte(), 0x10),
            DraftValidator.toRequest(bin, app.mqttdiscover.core.MqttVersion.V5).properties!!.correlationData!!.copyBytes(),
        )
    }

    @Test
    fun `copy keeps explicitly empty correlation data distinct from an omitted property`() {
        val d = factory.copyFrom(record(props = PublishProperties(correlationData = Payload.EMPTY)), "prod")
        assertEquals(Payload.EMPTY, DraftValidator.toRequest(d, app.mqttdiscover.core.MqttVersion.V5).properties!!.correlationData)
    }

    @Test
    fun `copy marks expiry as copied from received`() {
        val p = factory.copyFrom(record(props = PublishProperties(messageExpirySeconds = 42)), "prod").properties
        assertTrue(p.expiryEnabled && p.expiryCopiedFromReceived)
        assertEquals("42", p.expiryText)
        val zero = factory.copyFrom(record(props = PublishProperties(messageExpirySeconds = 0)), "prod").properties
        assertEquals("0", zero.expiryText)
        val none = factory.copyFrom(record(), "prod").properties
        assertTrue(!none.expiryEnabled && !none.expiryCopiedFromReceived)
    }

    @Test
    fun `payload above edit limit stays Original ABOVE_EDIT_LIMIT`() {
        val r = record(payload = ByteArray(1_001) { 'x'.code.toByte() })
        val p = assertIs<DraftPayload.Original>(factory.copyFrom(r, "prod").payload)
        assertSame(r.payload, p.payload)
        assertEquals(OriginalReason.ABOVE_EDIT_LIMIT, p.reason)
        assertIs<DraftPayload.Text>(factory.copyFrom(record(payload = ByteArray(1_000) { 'x'.code.toByte() }), "prod").payload)
    }

    @Test
    fun `invalid utf8 payload stays Original NOT_UTF8`() {
        val r = record(payload = byteArrayOf(0x61, 0xC3.toByte(), 0x28, 0xFF.toByte()))
        val d = factory.copyFrom(r, "prod")
        val p = assertIs<DraftPayload.Original>(d.payload)
        assertEquals(OriginalReason.NOT_UTF8, p.reason)
        assertSame(r.payload, DraftValidator.toRequest(d, app.mqttdiscover.core.MqttVersion.V5).payload)
    }

    @Test
    fun `amplifying JSON just below the edit limit is recognized without formatting`() {
        // Pretty-printing this would produce about 1 GB; recognition must stay token-only.
        val zeros = (1_000_000 - 2 * 999 + 1) / 2
        val s = "[".repeat(999) + List(zeros) { "0" }.joinToString(",") + "]".repeat(999)
        assertTrue(s.length <= 1_000_000)
        val d = DraftFactory(RuntimeLimits()).copyFrom(record(payload = s.encodeToByteArray()), "prod")
        assertEquals(TextFormat.JSON, (d.payload as DraftPayload.Text).format)
    }

    @Test
    fun `valid json payload becomes Text JSON, otherwise Text TEXT`() {
        assertEquals(DraftPayload.Text("""{"t":1}""", TextFormat.JSON), factory.copyFrom(record(), "prod").payload)
        assertEquals(
            DraftPayload.Text("mps=1.2", TextFormat.TEXT),
            factory.copyFrom(record(payload = "mps=1.2".encodeToByteArray()), "prod").payload,
        )
        assertEquals(DraftPayload.Text("", TextFormat.JSON), factory.copyFrom(record(payload = ByteArray(0)), "prod").payload)
    }

    @Test
    fun `record whose properties were not retained cannot be copied`() {
        assertFailsWith<IllegalArgumentException> { factory.copyFrom(record(props = null).copy(propertiesDropped = true), "prod") }
    }

    @Test
    fun `record without a kept payload cannot be copied`() {
        assertFailsWith<IllegalArgumentException> { factory.copyFrom(record(payload = null), "prod") }
    }

    @Test
    fun `retained clear is empty, retain on, QoS 1, no properties`() {
        val d = factory.retainedClear("plant/temp", "prod")
        assertEquals("plant/temp", d.topic)
        assertEquals(DraftPayload.Text("", TextFormat.JSON), d.payload)
        assertEquals(true, d.retain)
        assertEquals(Qos.AT_LEAST_ONCE, d.qos)
        assertEquals(DraftProperties(), d.properties)
        assertEquals(0, DraftValidator.encodedPayloadBytes(d))
    }

    @Test
    fun `blank draft and fresh revisions`() {
        val a = factory.blank("prod")
        val b = factory.blank("prod")
        assertEquals("", a.topic)
        assertEquals(Qos.AT_LEAST_ONCE, a.qos)
        assertEquals(false, a.retain)
        assertTrue(b.revision > a.revision)
    }
}
