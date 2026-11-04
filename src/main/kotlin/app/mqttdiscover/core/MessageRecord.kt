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
    /** `null` on MQTT 3.1.1. */
    val properties: PublishProperties?,
)
