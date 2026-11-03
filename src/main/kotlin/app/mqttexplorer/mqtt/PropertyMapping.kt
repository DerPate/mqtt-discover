package app.mqttexplorer.mqtt

import app.mqttexplorer.core.Payload
import app.mqttexplorer.core.PayloadFormat
import app.mqttexplorer.core.PublishProperties
import app.mqttexplorer.core.Qos
import app.mqttexplorer.core.UserProperty
import com.hivemq.client.mqtt.datatypes.MqttQos
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PayloadFormatIndicator
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish

internal object PropertyMapping {
    fun properties(p: Mqtt5Publish): PublishProperties = PublishProperties(
        contentType = p.contentType.map { it.toString() }.orElse(null),
        payloadFormat = p.payloadFormatIndicator.map {
            if (it == Mqtt5PayloadFormatIndicator.UTF_8) PayloadFormat.UTF_8 else PayloadFormat.UNSPECIFIED
        }.orElse(null),
        messageExpirySeconds = if (p.messageExpiryInterval.isPresent) p.messageExpiryInterval.asLong else null,
        responseTopic = p.responseTopic.map { it.toString() }.orElse(null),
        correlationData = p.correlationData.map { buf ->
            Payload.takeOwnership(ByteArray(buf.remaining()).also { buf.duplicate().get(it) })
        }.orElse(null),
        userProperties = p.userProperties.asList().map { UserProperty(it.name.toString(), it.value.toString()) },
    )

    fun qos(q: MqttQos): Qos = Qos.of(q.code)

    fun mqttQos(q: Qos): MqttQos = MqttQos.fromCode(q.code)!!
}
