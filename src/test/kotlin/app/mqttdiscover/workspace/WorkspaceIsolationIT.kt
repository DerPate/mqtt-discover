package app.mqttdiscover.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportProgress
import app.mqttdiscover.export.ExportRequest
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.mqtt.SubscriptionStatus
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.testing.HiveMqTlsBroker
import app.mqttdiscover.testing.TestPki
import app.mqttdiscover.testing.use
import app.mqttdiscover.ui.publish.PublishTarget
import app.mqttdiscover.ui.publish.ResultKind
import com.hivemq.client.mqtt.datatypes.MqttQos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Two workspaces of one app on the same HiveMQ CE broker and topics (task 16): each keeps its own tree, operations,
 * exports and recovery, whichever tab is selected.
 */
@Tag("integration")
class WorkspaceIsolationIT {
    @TempDir
    lateinit var dir: Path

    private fun profile(id: String, broker: HiveMqTlsBroker) = sampleProfile(id = id, name = "env-$id").copy(
        host = broker.host,
        port = broker.plainPort,
        clientId = "iso-$id-${System.nanoTime()}",
        security = SecurityMode.NONE,
        trust = null,
        identity = null,
        subscriptions = listOf(SubscriptionSpec("shared/#", Qos.AT_LEAST_ONCE)),
    )

    private suspend fun AppGraph.connected(p: EnvironmentProfile): WorkspaceRuntime {
        val w = assertIs<OpenResult.Opened>(workspaces.open(p.id)).runtime
        w.initializeProfile(p)
        w.connections.connect(p)
        withTimeout(20.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
        withTimeout(20.seconds) {
            w.subscriptions.subscriptions.first { l ->
                l.isNotEmpty() &&
                    l.all { it.status is SubscriptionStatus.Active }
            }
        }
        w.publisher.setTarget(PublishTarget(p.id, p.name, p.host, MqttVersion.V5, true, null))
        return w
    }

    private fun publish(broker: HiveMqTlsBroker, topic: String, text: String, retain: Boolean = false) = broker.helperClient().use { h ->
        h.publishWith().topic(topic).qos(MqttQos.AT_LEAST_ONCE).retain(retain).payload(text.toByteArray()).send()
    }

    private suspend fun WorkspaceRuntime.processed(n: Long) = withTimeout(20.seconds) {
        uiBridge.revisions.first { it.status.processed >= n }
    }

    @Test
    fun `same topics in two tabs stay separate through operations, exports and a broker restart`(): Unit = runBlocking {
        HiveMqTlsBroker(TestPki(Files.createTempDirectory("pki")), fixedPorts = true).start().use { broker ->
            val a = profile("a", broker)
            val b = profile("b", broker)
            val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, autoConnect = false)
            try {
                graph.profileStore.save(ProfilesDocument(profiles = listOf(a, b), lastActiveProfileId = null))
                graph.workspaces.updateProfiles(listOf("a", "b"))
                val wa = graph.connected(a)
                val wb = graph.connected(b)

                repeat(3) { publish(broker, "shared/t$it", "m$it") }
                wa.processed(3)
                wb.processed(3)

                // A sends while B is the selected tab: only A has the operation, the recall entry and the result.
                wa.publisher.edit { it.copy(topic = "shared/from-a", payload = DraftPayload.Text("hello", PayloadEncoding.TEXT)) }
                withTimeout(20.seconds) { wa.publisher.canSend.first { it } }
                graph.workspaces.select(wb.id)
                val bDraft = wb.publisher.draft.value
                wa.publisher.send()
                withTimeout(20.seconds) { wa.publisher.result.first { it?.kind == ResultKind.OK } }
                assertEquals(bDraft, wb.publisher.draft.value)
                assertEquals(emptyList(), wb.publishService.operations.value)
                assertEquals(1, wa.recall.entries().size)
                wa.processed(4)
                wb.processed(4)

                // A retained-clear batch of A finishes under A only.
                publish(broker, "shared/kept", "r", retain = true)
                wa.processed(5)
                wb.processed(5)
                val target = assertNotNull(wa.retainedClear.captureTarget())
                assertTrue(wa.retainedClear.start(target, listOf("shared/kept")))
                val batch = withTimeout(20.seconds) { wa.retainedClear.batch.first { it is ClearBatch.Finished } } as ClearBatch.Finished
                assertEquals(1, batch.sent)
                assertEquals(null, wb.retainedClear.batch.value)

                // An export of A while B is selected contains A's history only.
                val file = dir.resolve("a.jsonl")
                val export = wa.exporter.start(ExportRequest(ExportScope.Subtree("shared"), ExportMode.SCRIPTS, file, null, null))
                val done = withTimeout(20.seconds) { export.progress.first { it !is ExportProgress.Running } }
                assertIs<ExportProgress.Done>(done)
                assertEquals(wa.stateOwner.withState { history.recordsUnder("shared").size }, file.readLines().size)

                // Both tabs recover on their own after a broker restart and keep receiving.
                val before = wa.uiBridge.revisions.value.status.processed to wb.uiBridge.revisions.value.status.processed
                broker.restart()
                withTimeout(60.seconds) { wa.connections.state.first { it is ConnectionState.Reconnecting } }
                for (w in listOf(wa, wb)) {
                    withTimeout(90.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
                    withTimeout(30.seconds) {
                        w.subscriptions.subscriptions.first { l -> l.all { it.status is SubscriptionStatus.Active } }
                    }
                }
                publish(broker, "shared/after", "x")
                wa.processed(before.first + 1)
                wb.processed(before.second + 1)
                assertEquals(wa.id, graph.identities.owner(BrokerClientKey.of(a.host, a.port, a.clientId)))
                assertEquals(wb.id, graph.identities.owner(BrokerClientKey.of(b.host, b.port, b.clientId)))
            } finally {
                graph.shutdown()
            }
        }
    }

    @Test
    fun `cancelling a password prompt in one tab leaves the other connected`(): Unit = runBlocking {
        HiveMqTlsBroker(TestPki(Files.createTempDirectory("pki"))).start().use { broker ->
            val a = profile("a", broker).copy(username = "operator")
            val b = profile("b", broker)
            val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, autoConnect = false)
            try {
                graph.workspaces.updateProfiles(listOf("a", "b"))
                val wb = graph.connected(b)
                val wa = assertIs<OpenResult.Opened>(graph.workspaces.open("a")).runtime
                wa.connections.connect(a)
                withTimeout(20.seconds) { wa.connections.state.first { it is ConnectionState.SecretRequired } }
                wa.connections.cancelSecretPrompt()
                withTimeout(20.seconds) { wa.connections.state.first { it == ConnectionState.Disconnected } }
                assertTrue(wb.connections.state.value is ConnectionState.Connected)
                publish(broker, "shared/x", "y")
                wb.processed(1)
                assertEquals(0L, wa.uiBridge.revisions.value.status.processed)
            } finally {
                graph.shutdown()
            }
        }
    }
}
