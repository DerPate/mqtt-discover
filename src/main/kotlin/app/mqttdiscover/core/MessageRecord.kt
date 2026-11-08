package app.mqttdiscover.core

import java.time.Instant

data class MessageRecord(
    val receiveId: Long,
    val generation: Generation,
    val topic: String,
    val receivedAt: Instant,
    val receivedNanos: Long,
    /** `null` when the payload was not retained (rejected for size or memory). */
    val payload: Payload?,
    val payloadSize: Int,
    val qos: Qos,
    val retain: Boolean,
    /** `null` on MQTT 3.1.1, or when [propertiesDropped]. */
    val properties: PublishProperties?,
    /** MQTT 5 properties were received but not kept because of the memory limit (D24). */
    val propertiesDropped: Boolean = false,
) {
    val propertyRetention: PropertyRetention
        get() = when {
            propertiesDropped -> PropertyRetention.NOT_RETAINED
            properties == null -> PropertyRetention.NOT_APPLICABLE
            else -> PropertyRetention.RETAINED
        }
}

/** Whether a record still has its MQTT 5 properties; NOT_RETAINED never reads as an MQTT 3.1.1 delivery. */
enum class PropertyRetention { NOT_APPLICABLE, RETAINED, NOT_RETAINED }
