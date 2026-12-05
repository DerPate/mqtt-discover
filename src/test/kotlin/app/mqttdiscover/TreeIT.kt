package app.mqttdiscover

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.diag.LatencyStage
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Slice 2 exit gate: 250 topics at 500 msg/s for 20 s through the real broker, owner thread and UI bridge. */
@Tag("integration")
class TreeIT {
    private val topics = 250
    private val rate = 500
    private val seconds = 20

    @Test
    fun `sustained traffic keeps revisions periodic and counts exact`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("tree-it")
        val pki = TestPki(dir)
        HiveMqTlsBroker(pki).start().use { broker ->
            val files = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
            val profile = EnvironmentProfile(
                "load", "load", broker.host, broker.port, "it-tree", MqttVersion.V5,
                TrustConfig.CaFile(pki.caPem), IdentityReference.PemFiles(files.cert, files.key), null,
                listOf(SubscriptionSpec("load/#", Qos.AT_LEAST_ONCE)),
            )
            val graph = AppGraph(configFile = dir.resolve("profiles.json"))
            val workspace = graph.createWorkspace(profile.id)
            try {
                workspace.subscriptions.load(profile.subscriptions)
                workspace.connections.connect(profile)
                withTimeout(15.seconds) { workspace.connections.state.first { it is ConnectionState.Connected } }
                withTimeout(15.seconds) {
                    workspace.subscriptions.subscriptions.first { s -> s.all { it.status is SubscriptionStatus.Active } }
                }

                val publishing = AtomicBoolean(true)
                val gaps = mutableListOf<Long>()
                val watcher = launch {
                    var last = System.nanoTime()
                    workspace.uiBridge.revisions.takeWhile { publishing.get() }.collect {
                        val now = System.nanoTime()
                        gaps += (now - last) / 1_000_000
                        last = now
                    }
                }
                val total = topics * rate * seconds / topics
                val published = async(Dispatchers.IO) {
                    broker.helperClient().use { h ->
                        val start = System.nanoTime()
                        val periodNanos = 1_000_000_000L / rate
                        for (i in 0 until total) {
                            val due = start + i * periodNanos
                            while (System.nanoTime() < due) LockSupport.parkNanos(due - System.nanoTime())
                            h.publishWith().topic("load/site-${i % 25}/dev-${i % topics}").qos(MqttQos.AT_LEAST_ONCE)
                                .payload("{\"seq\":$i}".toByteArray()).send()
                        }
                    }
                    total
                }
                val sent = published.await()
                publishing.set(false)
                watcher.join()

                val final = withTimeout(15.seconds) { workspace.uiBridge.revisions.first { it.totalMessages >= sent } }
                assertEquals(sent.toLong(), final.totalMessages)
                assertEquals(topics, final.totalTopics)
                assertEquals(0, final.status.ingressLoss)

                val steady = gaps.drop(2)
                assertTrue(steady.size >= seconds * 3, "too few revisions: ${steady.size}")
                assertTrue(steady.max() <= 300, "longest gap between revisions ${steady.max()} ms")

                val lat = graph.latency.snapshot()
                val p95 = lat.getValue(LatencyStage.CALLBACK_TO_PROCESSED).p95Ms + lat.getValue(LatencyStage.PROCESSED_TO_HANDOFF).p95Ms
                assertTrue(p95 < 1_000, "callback→handoff p95 $p95 ms ($lat)")
                println("TreeIT: sent=$sent revisions=${gaps.size} maxGap=${steady.max()}ms latency=$lat")
            } finally {
                graph.shutdown()
            }
        }
    }
}
