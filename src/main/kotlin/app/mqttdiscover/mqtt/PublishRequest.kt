package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.PublishProperties
import app.mqttdiscover.core.Qos

/** Immutable request captured at Send (spec §5). [properties] is `null` on MQTT 3.1.1. */
data class PublishRequest(val topic: String, val payload: Payload, val qos: Qos, val retain: Boolean, val properties: PublishProperties?)
