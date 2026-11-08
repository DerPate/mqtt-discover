package app.mqttdiscover.runtime

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.UserProperty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordFootprintTest {
    @Test
    fun `no properties cost nothing`() {
        assertEquals(0, RecordFootprint.propertiesBytes(null))
    }

    @Test
    fun `empty body with large properties is covered`() {
        val r = rec(topic = "t", text = "", props = heavyProps(bytes = 65_535, chars = 65_535))
        val props = RecordFootprint.propertiesBytes(r.properties)
        assertTrue(props >= 65_535 + 2L * 65_535, "properties estimate $props")
        assertTrue(RecordFootprint.retainedBytes(r) >= props + 2 * r.topic.length, "record estimate ${RecordFootprint.retainedBytes(r)}")
        assertEquals(RecordFootprint.retainedBytes(r), IngressQueue.estimatedBytes(r))
    }

    @Test
    fun `duplicates, non-ASCII and empty-present values all count`() {
        val one = PublishProperties(userProperties = listOf(UserProperty("ä", "🚀")))
        val two = PublishProperties(userProperties = listOf(UserProperty("ä", "🚀"), UserProperty("ä", "🚀")))
        assertTrue(RecordFootprint.propertiesBytes(two) > RecordFootprint.propertiesBytes(one))
        val empty = PublishProperties(contentType = "", responseTopic = "", correlationData = Payload.takeOwnership(ByteArray(0)))
        assertTrue(RecordFootprint.propertiesBytes(empty) > RecordFootprint.propertiesBytes(PublishProperties()))
        val nonAscii = PublishProperties(contentType = "ü".repeat(1_000))
        assertTrue(RecordFootprint.propertiesBytes(nonAscii) >= 2_000)
    }

    @Test
    fun `a rejected body still costs its properties`() {
        val r = rec(text = null, size = 30_000_000, props = heavyProps(chars = 10_000))
        assertTrue(RecordFootprint.retainedBytes(r) >= 20_000)
        assertTrue(RecordFootprint.retainedBytes(r) < 30_000_000)
    }
}
