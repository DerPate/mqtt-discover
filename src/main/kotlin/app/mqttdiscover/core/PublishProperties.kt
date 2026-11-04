package app.mqttdiscover.core

data class UserProperty(val name: String, val value: String)

enum class PayloadFormat { UNSPECIFIED, UTF_8 }

/** MQTT 5 PUBLISH properties. `null` means omitted, which MQTT distinguishes from explicit zero/empty values. */
data class PublishProperties(
    val contentType: String? = null,
    val payloadFormat: PayloadFormat? = null,
    val messageExpirySeconds: Long? = null,
    val responseTopic: String? = null,
    val correlationData: Payload? = null,
    val userProperties: List<UserProperty> = emptyList(),
)
