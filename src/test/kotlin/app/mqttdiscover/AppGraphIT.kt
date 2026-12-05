package app.mqttdiscover

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SecretKind
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The slice 1 walk-through (connect → password prompt → Connected → add filter → messages) on the app's real wiring. */
@Tag("integration")
class AppGraphIT {
    @Test
    fun `walk-through over mTLS with a PFX bundle`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("walk")
        val pki = TestPki(dir)
        HiveMqTlsBroker(pki).start().use { broker ->
            val bundle = pki.writePkcs12("explorer" to pki.clientCert("explorer"), password = "s3cret".toCharArray())
            val profile = EnvironmentProfile(
                "demo", "demo-local", broker.host, broker.port, "it-walk", MqttVersion.V5,
                TrustConfig.CaFile(pki.caPem), IdentityReference.Pkcs12(bundle, "explorer"), null,
                listOf(SubscriptionSpec("demo/#", Qos.AT_LEAST_ONCE)),
            )
            val report = dir.resolve("report.json")
            val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = report)
            val workspace = graph.createWorkspace(profile.id)
            val inbox = Channel<MessageRecord>(Channel.UNLIMITED)
            workspace.connections.addMessageSink { inbox.trySend(it) }
            suspend fun awaitState(p: (ConnectionState) -> Boolean) = withTimeout(15.seconds) { workspace.connections.state.first(p) }
            try {
                workspace.subscriptions.load(profile.subscriptions)
                workspace.connections.connect(profile)

                val ask = awaitState { it is ConnectionState.SecretRequired } as ConnectionState.SecretRequired
                assertEquals(ConnectionState.SecretRequired("demo", SecretKind.BUNDLE_PASSWORD, bundle, null), ask)

                workspace.connections.provideSecret("demo", SecretKind.BUNDLE_PASSWORD, "wrong".toCharArray())
                val again = awaitState { it is ConnectionState.SecretRequired && it.error != null } as ConnectionState.SecretRequired
                assertEquals("Wrong password. The bundle could not be opened.", again.error)

                workspace.connections.provideSecret("demo", SecretKind.BUNDLE_PASSWORD, "s3cret".toCharArray())
                assertIs<ConnectionState.Connected>(awaitState { it is ConnectionState.Connected })

                withTimeout(15.seconds) {
                    workspace.subscriptions.subscriptions.first { s -> s.all { it.status is SubscriptionStatus.Active } }
                }
                assertEquals(null, workspace.subscriptions.add(SubscriptionSpec("plant/#", Qos.AT_MOST_ONCE)))
                assertEquals("plant/# is already in the list.", workspace.subscriptions.add(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)))
                withTimeout(15.seconds) {
                    workspace.subscriptions.subscriptions.first { s -> s.size == 2 && s.all { it.status is SubscriptionStatus.Active } }
                }

                broker.helperClient().use { h ->
                    h.publishWith().topic("plant/line1/press").qos(MqttQos.AT_LEAST_ONCE).payload("{\"bar\":4.2}".toByteArray()).send()
                }
                val r = withTimeout(15.seconds) { inbox.receive() }
                assertEquals("plant/line1/press", r.topic)
                assertEquals(workspace.connections.generation.value, r.generation)
                assertEquals(1, graph.callbackRate.snapshot().total)

                workspace.connections.disconnect()
                assertEquals(ConnectionState.Disconnected, awaitState { it == ConnectionState.Disconnected })
                withTimeout(15.seconds) {
                    workspace.subscriptions.subscriptions.first { s ->
                        s.all {
                            it.status ==
                                SubscriptionStatus.NotSubscribed
                        }
                    }
                }
            } finally {
                graph.shutdown()
            }
            assertTrue(Files.readString(report).contains("\"received\" : 1"))
        }
    }
}
