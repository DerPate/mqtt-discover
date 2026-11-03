package app.mqttexplorer.core

data class SubscriptionSpec(val filter: String, val qos: Qos)
