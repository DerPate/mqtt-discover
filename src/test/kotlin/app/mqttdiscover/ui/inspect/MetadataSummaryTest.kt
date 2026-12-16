package app.mqttdiscover.ui.inspect

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.UserProperty
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class MetadataSummaryTest {
    private fun record(p: PublishProperties?) =
        MessageRecord(1, Generation(1), "t", Instant.EPOCH, 0, Payload.utf8("x"), 1, Qos.AT_MOST_ONCE, false, p)

    @Test
    fun `properties summary counts set properties and user properties`() {
        val p = PublishProperties(contentType = "application/json", responseTopic = "r", userProperties = listOf(UserProperty("a", "1")))
        assertEquals("2 properties · 1 user property", propertiesSummary(record(p), MqttVersion.V5))
        assertEquals(
            "1 property · 0 user properties",
            propertiesSummary(record(PublishProperties(messageExpirySeconds = 5)), MqttVersion.V5),
        )
        assertEquals("0 properties · 0 user properties", propertiesSummary(record(null), MqttVersion.V5))
    }

    @Test
    fun `properties summary on 3_1_1 and when properties were dropped`() {
        assertEquals("MQTT 3.1.1: no properties", propertiesSummary(record(null), MqttVersion.V3_1_1))
        val dropped = record(null).copy(propertiesDropped = true)
        assertEquals("Properties not retained", propertiesSummary(dropped, MqttVersion.V5))
    }

    @Test
    fun `metadata starts as one line below 760 dp of app height and the user's choice wins`() {
        assertEquals(false, metadataOpen(null, 700.dp))
        assertEquals(true, metadataOpen(null, 760.dp))
        assertEquals(true, metadataOpen(null, Dp.Unspecified))
        assertEquals(true, metadataOpen(true, 600.dp))
        assertEquals(false, metadataOpen(false, 1000.dp))
    }

    @Test
    fun `gutter fits the widest of the first and last labels, at least three digits`() {
        assertEquals(3, gutterChars("1", "42"))
        assertEquals(10, gutterChars("0", "26,214,384"))
    }
}
