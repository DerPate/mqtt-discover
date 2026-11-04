package app.mqttdiscover.core

data class SubscriptionSpec(val filter: String, val qos: Qos)
