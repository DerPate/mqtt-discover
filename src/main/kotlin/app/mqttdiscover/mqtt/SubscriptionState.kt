package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec

data class SubscriptionState(val spec: SubscriptionSpec, val status: SubscriptionStatus)

sealed interface SubscriptionStatus {
    data object NotSubscribed : SubscriptionStatus
    data object Pending : SubscriptionStatus
    data class Active(val granted: Qos) : SubscriptionStatus
    data class Failed(val reason: String) : SubscriptionStatus
    data object Removing : SubscriptionStatus
}
