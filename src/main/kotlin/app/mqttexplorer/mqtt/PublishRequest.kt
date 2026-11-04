package app.mqttexplorer.mqtt

import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.PublishProperties
import app.mqttexplorer.core.Qos

/** Immutable request captured at Send (spec §5). [properties] is `null` on MQTT 3.1.1. */
data class PublishRequest(val topic: String, val payload: Payload, val qos: Qos, val retain: Boolean, val properties: PublishProperties?)
