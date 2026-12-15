package app.mqttdiscover.tour

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode

/** The profile of the temporary workspace the tour runs on from the welcome card (D45); never saved. */
object TourSample {
    const val PROFILE_ID = "tour-sample"

    val profile = EnvironmentProfile(
        id = PROFILE_ID,
        name = "Tour · sample data",
        host = "localhost",
        port = 1883,
        clientId = "mqtt-discover-tour",
        version = MqttVersion.V5,
        trust = null,
        identity = null,
        username = null,
        subscriptions = listOf(SubscriptionSpec("#", Qos.AT_MOST_ONCE)),
        security = SecurityMode.NONE,
    )

    /** The sample topics, like the mockup's: 16 under `plant/` and 24 under `fleet/`. */
    val topics: List<String> = buildList {
        for (line in 1..3) {
            add("plant/line-$line/press/temp")
            add("plant/line-$line/press/state")
            add("plant/line-$line/conveyor/speed")
            add("plant/line-$line/robot/arm-1/pose")
            add("plant/line-$line/robot/arm-2/pose")
        }
        add("plant/status")
        for (truck in 1..12) {
            val id = "truck-%02d".format(truck)
            add("fleet/$id/gps")
            add("fleet/$id/fuel")
        }
    }
}
