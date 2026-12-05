package app.mqttdiscover.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.ProfilesDocument
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.FakeMqttConnection
import app.mqttdiscover.ui.publish.PublishTarget
import app.mqttdiscover.ui.publish.ResultKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Asynchronous work completes against the workspace that started it, whatever tab is selected by then (D34). */
class WorkspaceIntentTest {
    @TempDir
    lateinit var dir: Path

    private val broker = FakeBroker()
    private val plant = sampleProfile(id = "a", name = "Plant").copy(security = SecurityMode.NONE, clientId = "plant")
    private val fleet = sampleProfile(id = "b", name = "Fleet").copy(security = SecurityMode.NONE, clientId = "fleet")

    private fun graph() = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker).also {
        it.profileStore.save(ProfilesDocument(profiles = listOf(plant, fleet), lastActiveProfileId = null))
        it.workspaces.restore(ProfilesDocument(profiles = listOf(plant, fleet), lastActiveProfileId = null, workspaces = emptyList()))
    }

    private suspend fun AppGraph.connected(p: EnvironmentProfile): Pair<WorkspaceRuntime, FakeMqttConnection> {
        val w = assertIs<OpenResult.Opened>(workspaces.open(p.id)).runtime
        w.connections.connect(p)
        withTimeout(5.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
        w.publisher.setTarget(PublishTarget(p.id, p.name, p.host, MqttVersion.V5, true, BrokerCapabilities(Qos.EXACTLY_ONCE, true, null)))
        return w to broker.last
    }

    @Test
    fun lateCompletionTargetsCapturedWorkspaceAfterTabSelectionChanges(): Unit = runBlocking {
        val graph = graph()
        try {
            val (a, aLink) = graph.connected(plant)
            val (b, bLink) = graph.connected(fleet)
            a.publisher.edit { it.copy(topic = "plant/cmd", payload = DraftPayload.Text("on", PayloadEncoding.TEXT)) }
            withTimeout(5.seconds) { a.publisher.canSend.first { it } }
            val gate = CompletableDeferred<Unit>()
            broker.publishGate = gate
            a.publisher.send()
            withTimeout(5.seconds) { while (aLink.published.isEmpty()) kotlinx.coroutines.delay(10) }

            graph.workspaces.select(b.id)
            val bBefore = Triple(b.publisher.draft.value, b.publisher.result.value, b.uiBridge.revisions.value.status.processed)
            gate.complete(Unit)

            val done = withTimeout(5.seconds) { a.publisher.result.first { it?.kind == ResultKind.OK } }
            assertTrue("plant/cmd" in done!!.text, done.text)
            assertEquals(bBefore, Triple(b.publisher.draft.value, b.publisher.result.value, b.uiBridge.revisions.value.status.processed))
            assertEquals(listOf("plant/cmd"), aLink.published.map { it.topic })
            assertEquals(emptyList(), bLink.published, "no network call on B")
            assertEquals(emptyList(), b.publishService.operations.value)
            assertEquals(listOf("plant/cmd"), a.recall.entries().map { it.topic })
            assertEquals(emptyList(), b.recall.entries())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `opening another tab never resets or reconnects the first`(): Unit = runBlocking {
        val graph = graph()
        try {
            val (a, aLink) = graph.connected(plant)
            aLink.emit("plant/temp")
            withTimeout(5.seconds) { a.uiBridge.revisions.first { it.status.processed == 1L } }
            val generation = a.connections.generation.value
            graph.connected(fleet)
            assertEquals(generation, a.connections.generation.value)
            assertTrue(a.connections.state.value is ConnectionState.Connected)
            assertEquals(1L, a.uiBridge.revisions.value.status.processed, "no workspace reset ran on A")
            assertEquals(2, broker.connections.size)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `closing a workspace returns its storage, identity and recall and leaves the other alone`(): Unit = runBlocking {
        val graph = graph()
        try {
            val (a, aLink) = graph.connected(plant)
            val (b, bLink) = graph.connected(fleet)
            repeat(3) { aLink.emit("plant/t$it", "x".repeat(1_000)) }
            bLink.emit("fleet/t", "y".repeat(500))
            withTimeout(5.seconds) { a.uiBridge.revisions.first { it.status.processed == 3L } }
            withTimeout(5.seconds) { b.uiBridge.revisions.first { it.status.processed == 1L } }
            a.publisher.edit { it.copy(topic = "plant/cmd", payload = DraftPayload.Text("on", PayloadEncoding.TEXT)) }
            withTimeout(5.seconds) { a.publisher.canSend.first { it } }
            a.publisher.send()
            withTimeout(5.seconds) { a.publisher.result.first { it?.kind == ResultKind.OK } }

            graph.workspaces.close(a.id)
            val bStorage = b.stateOwner.withState { ledger.usedBytes }
            assertEquals(bStorage, graph.resourceBudget.used(ResourceKind.STORAGE_BYTES))
            assertEquals(1L, graph.resourceBudget.used(ResourceKind.EXACT_TOPICS))
            assertEquals(0L, graph.resourceBudget.used(ResourceKind.TRANSIENT_BYTES))
            assertNull(graph.identities.owner(BrokerClientKey.of(plant.host, plant.port, plant.clientId)))
            assertEquals(b.id, graph.identities.owner(BrokerClientKey.of(fleet.host, fleet.port, fleet.clientId)))
            assertEquals(emptyList(), graph.recallPool.all.value.filter { it.workspaceId == a.id })
            assertTrue(b.connections.state.value is ConnectionState.Connected)
        } finally {
            graph.shutdown()
        }
    }
}
