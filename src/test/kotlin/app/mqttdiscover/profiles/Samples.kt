package app.mqttdiscover.profiles

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import kotlin.io.path.Path

fun sampleProfile(
    id: String = "1",
    name: String = "prod-eu",
    identity: IdentityReference = IdentityReference.Pkcs12(Path("/certs/prod-eu-client.pfx"), "explorer"),
) = EnvironmentProfile(
    id = id,
    name = name,
    host = "mqtt.prod-eu.internal",
    port = 8883,
    clientId = "mqtt-discover-prod-01",
    version = MqttVersion.V5,
    trust = TrustConfig.CaFile(Path("/certs/internal-root-ca.pem")),
    identity = identity,
    username = null,
    subscriptions = listOf(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE), SubscriptionSpec("fleet/#", Qos.AT_MOST_ONCE)),
)
