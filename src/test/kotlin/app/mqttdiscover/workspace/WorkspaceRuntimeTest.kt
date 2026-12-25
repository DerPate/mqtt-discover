package app.mqttdiscover.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.diag.ProcessMemorySampler
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.payload.JsonFolds
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.FakeMqttConnection
import app.mqttdiscover.ui.RightTab
import app.mqttdiscover.ui.export.ExportUiState
import app.mqttdiscover.ui.workspace.WorkspaceUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class WorkspaceRuntimeTest {
    @TempDir lateinit var dir: Path
    private val broker = FakeBroker()

    private fun graph() = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)

    private suspend fun connect(workspace: WorkspaceRuntime): FakeMqttConnection {
        val id = workspace.profileId
        val profile =
            EnvironmentProfile(id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null, emptyList(), security = SecurityMode.NONE)
        workspace.connections.connect(profile)
        withTimeout(5.seconds) { workspace.connections.state.first { it is ConnectionState.Connected } }
        return broker.last
    }

    private fun profileWith(id: String, vararg filters: String) = EnvironmentProfile(
        id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null,
        filters.map { SubscriptionSpec(it, Qos.AT_LEAST_ONCE) },
        security = SecurityMode.NONE,
    )

    private fun WorkspaceRuntime.filters() = subscriptions.subscriptions.value.map { it.spec.filter }

    private suspend fun WorkspaceRuntime.connected(profile: EnvironmentProfile) {
        connect(profile)
        withTimeout(5.seconds) { connections.state.first { it is ConnectionState.Connected } }
    }

    private suspend fun WorkspaceRuntime.disconnected() {
        connections.disconnect()
        withTimeout(5.seconds) { connections.state.first { it == ConnectionState.Disconnected } }
    }

    @Test
    fun `subscriptions saved while connected wait for the next Connect`(): Unit = runBlocking {
        val graph = graph()
        try {
            val old = profileWith("a", "old/#")
            val new = profileWith("a", "new/#")
            val w = graph.createWorkspace("a")
            w.initializeProfile(old)
            w.connected(old)
            w.profileSaved(old, new, idle = false)
            assertEquals(listOf("old/#"), w.filters())
            w.disconnected()
            w.connected(new)
            assertEquals(listOf("new/#"), w.filters())
            withTimeout(5.seconds) { while (broker.last.subscribeCalls.isEmpty()) delay(10) }
            assertEquals(listOf(listOf(SubscriptionSpec("new/#", Qos.AT_LEAST_ONCE))), broker.last.subscribeCalls)
            w.subscriptions.add(SubscriptionSpec("extra/#", Qos.AT_LEAST_ONCE))
            w.disconnected()
            w.connected(new)
            assertEquals(listOf("new/#", "extra/#"), w.filters(), "applied once")
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `subscriptions saved while idle apply at once`(): Unit = runBlocking {
        val graph = graph()
        try {
            val w = graph.createWorkspace("a")
            w.initializeProfile(profileWith("a", "old/#"))
            w.profileSaved(profileWith("a", "old/#"), profileWith("a", "new/#"), idle = true)
            assertEquals(listOf("new/#"), w.filters())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `the last of several saves wins`(): Unit = runBlocking {
        val graph = graph()
        try {
            val (old, new, newer) = listOf("old/#", "new/#", "newer/#").map { profileWith("a", it) }
            val w = graph.createWorkspace("a")
            w.initializeProfile(old)
            w.connected(old)
            w.profileSaved(old, new, idle = false)
            w.profileSaved(new, newer, idle = false)
            w.disconnected()
            w.connected(newer)
            assertEquals(listOf("newer/#"), w.filters())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `edits made in the session survive a reconnect when the saved subscriptions did not change`(): Unit = runBlocking {
        val graph = graph()
        try {
            val old = profileWith("a", "old/#")
            val w = graph.createWorkspace("a")
            w.initializeProfile(old)
            w.connected(old)
            w.subscriptions.add(SubscriptionSpec("session/#", Qos.AT_LEAST_ONCE))
            w.profileSaved(old, old.copy(port = 1884), idle = false)
            w.disconnected()
            w.connected(old)
            assertEquals(listOf("old/#", "session/#"), w.filters())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `deleting the profile leaves nothing pending`(): Unit = runBlocking {
        val graph = graph()
        try {
            val old = profileWith("a", "old/#")
            val w = graph.createWorkspace("a")
            w.initializeProfile(old)
            w.connected(old)
            w.profileSaved(old, profileWith("a", "new/#"), idle = false)
            w.profileSaved(old, null, idle = false)
            w.disconnected()
            w.connected(old)
            assertEquals(listOf("old/#"), w.filters())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `pending edits wait through an automatic reconnect`(): Unit = runBlocking {
        val graph = graph()
        try {
            val old = profileWith("a", "old/#")
            val w = graph.createWorkspace("a")
            w.initializeProfile(old)
            w.connected(old)
            w.profileSaved(old, profileWith("a", "new/#"), idle = false)
            broker.last.loseConnection()
            withTimeout(5.seconds) { w.connections.state.first { it !is ConnectionState.Connected } }
            withTimeout(10.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
            assertEquals(listOf("old/#"), w.filters())
            w.disconnected()
            w.connected(old)
            assertEquals(listOf("new/#"), w.filters(), "the next explicit Connect applies them")
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `the startup connect loads the profile's subscriptions and connects`(): Unit = runBlocking {
        val graph = graph()
        try {
            val w = graph.createWorkspace("a")
            w.initializeProfile(profileWith("a", "start/#"), connect = true)
            withTimeout(5.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
            assertEquals(listOf("start/#"), w.filters())
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `four workspaces share one history and topology envelope and close releases it`(): Unit = runBlocking {
        val graph = AppGraph(
            limits = RuntimeLimits(historyMaxCount = 2, topologyMaxTopics = 3, topologyBudgetBytes = 2_100),
            configFile = dir.resolve("profiles.json"),
            reportPath = null,
            connectionFactory = broker,
        )
        try {
            val workspaces = (1..4).map { graph.createWorkspace("$it") }
            val transports = workspaces.map { connect(it) }
            for ((workspace, transport) in workspaces.zip(transports)) {
                repeat(100) { transport.emit("${workspace.profileId}/topic") }
                withTimeout(5.seconds) { workspace.uiBridge.revisions.first { it.status.processed == 100L } }
            }
            assertEquals(3L, graph.resourceBudget.used(ResourceKind.EXACT_TOPICS))
            assertEquals(2L, graph.resourceBudget.used(ResourceKind.HISTORY_COUNT))
            assertTrue(graph.resourceBudget.used(ResourceKind.STRUCTURE_BYTES) in 1..2_100)
            assertEquals(100L, workspaces.last().uiBridge.revisions.value.status.untrackedDeliveries)
            workspaces.forEach { it.close() }
            ResourceKind.entries.forEach { assertEquals(0L, graph.resourceBudget.used(it), it.name) }
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun equalLocalIdsStayIsolatedAndCloseReleasesOnlyOneWorkspace(): Unit = runBlocking {
        val graph = graph()
        try {
            val a = graph.createWorkspace("a")
            val b = graph.createWorkspace("b")
            val transportA = connect(a)
            val transportB = connect(b)
            transportA.emit("a/topic")
            transportB.emit("b/topic")
            for (w in listOf(a, b)) {
                withTimeout(5.seconds) { w.uiBridge.revisions.first { it.totalMessages == 1L } }
                val rows = w.stateOwner.withState { history.recordsUnder(w.profileId) }
                assertEquals(
                    listOf(Triple("${w.profileId}/topic", Generation(1), 1L)),
                    rows.map {
                        Triple(it.topic, it.generation, it.receiveId)
                    },
                )
                assertEquals(setOf(w.profileId), w.stateOwner.withState { index.root.children.keys.toSet() })
                w.publisher.edit { it.copy(topic = "${w.profileId}/draft") }
            }
            assertEquals("a/draft", a.publisher.draft.value.topic)
            assertEquals("b/draft", b.publisher.draft.value.topic)

            a.close()
            assertTrue(transportA.disconnected)
            assertFalse(a.scope.isActive)
            assertTrue(b.scope.isActive)
            assertFalse(transportB.disconnected)
            transportB.emit("b/second")
            withTimeout(5.seconds) { b.uiBridge.revisions.first { it.totalMessages == 2L } }
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `a completion from a closed workspace cannot resolve against a reopened profile`(): Unit = runBlocking {
        val graph = graph()
        try {
            val old = graph.createWorkspace("saved")
            val late = old.localIntent()
            old.close()
            val reopened = graph.createWorkspace("saved")
            assertNotEquals(old.id, reopened.id)
            assertEquals(late.generation, reopened.connections.generation.value)
            assertFalse(old.isCurrent(late))
            assertFalse(reopened.isCurrent(late))
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `clearing or replacing a connection invalidates its outstanding intents`(): Unit = runBlocking {
        val graph = graph()
        try {
            val workspace = graph.createWorkspace("saved")
            val first = workspace.localIntent()
            val second = workspace.localIntent()
            assertNull(second.attemptId)
            assertTrue(second.revision > first.revision)
            val transport = connect(workspace)
            val tied = assertNotNull(workspace.transportIntent())
            assertEquals(workspace.connections.attemptId, tied.attemptId)
            transport.loseConnection()
            // The loss is applied under the connection lock, which may still be held just after Connected was published;
            // waiting for Connected alone could see the old state (failed the v0.3.0 Release job).
            withTimeout(5.seconds) { workspace.connections.state.first { it is ConnectionState.Reconnecting } }
            withTimeout(5.seconds) { workspace.connections.state.first { it is ConnectionState.Connected } }
            assertFalse(workspace.isCurrent(tied))
            val replacement = assertNotNull(workspace.transportIntent())
            assertTrue(assertNotNull(replacement.attemptId) > assertNotNull(tied.attemptId))
            val local = workspace.localIntent()
            workspace.clearWorkspace()
            assertFalse(workspace.isCurrent(local))
            assertTrue(workspace.localIntent().revision > local.revision)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `a renamed profile is known at once without composition`(): Unit = runBlocking {
        val graph = graph()
        try {
            graph.settings.saveProfiles(listOf(sampleProfile(id = "a", name = "A")), "a")
            graph.createWorkspace("a")
            graph.settings.saveProfiles(listOf(sampleProfile(id = "a", name = "A2")), "a")
            assertEquals("A2", withContext(Dispatchers.IO) { graph.settings.profileName("a") })
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `the shutdown hook retains the final process report after workspace disposal`(): Unit = runBlocking {
        val graph = graph()
        try {
            val workspace = graph.createWorkspace("saved")
            connect(workspace).emit("saved/topic")
            withTimeout(5.seconds) { workspace.uiBridge.revisions.first { it.totalMessages == 1L } }
        } finally {
            graph.shutdown()
        }
        assertEquals(1L, graph.diagnostics.snapshot().counters.processed)
    }

    @Test
    fun `inspection controls and export dialogs belong to their workspace`(): Unit = runBlocking {
        val graph = graph()
        try {
            val a = WorkspaceUiState(graph.createWorkspace("a"))
            val b = WorkspaceUiState(graph.createWorkspace("b"))
            a.selection.rightClick("a/topic")
            a.inspector.find("needle")
            a.inspector.setMode(ViewMode.RAW)
            a.rightTab = RightTab.PUBLISH
            a.notice = "copied"
            a.exports.open(ExportScope.Topic("a/topic"))
            withTimeout(5.seconds) { a.exports.state.first { it is ExportUiState.Dialog } }
            a.inspector.folds.folds = JsonFolds.COLLAPSED
            assertEquals("needle", a.inspector.query)
            assertEquals(JsonFolds.COLLAPSED, a.inspector.folds.folds)
            assertEquals(JsonFolds(), b.inspector.folds.folds)
            assertEquals(ViewMode.RAW, a.inspector.viewMode)
            assertNull(b.selection.anchor)
            assertEquals("", b.inspector.query)
            assertEquals(ViewMode.FORMATTED, b.inspector.viewMode)
            assertEquals(RightTab.INSPECT, b.rightTab)
            assertNull(b.notice)
            assertEquals(ExportUiState.Idle, b.exports.state.value)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `a slow process-memory read never holds up the state-owner thread`(): Unit = runBlocking {
        // On Windows OSHI takes 12-50 ms per read, and about 2 s for the first one (TreeIT investigation).
        val release = CountDownLatch(1)
        val sampler = ProcessMemorySampler(read = {
            release.await(5, TimeUnit.SECONDS)
            42L
        })
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker, memory = sampler)
        try {
            val workspace = graph.createWorkspace("a")
            val took = measureTime { workspace.uiBridge.tickNow() }
            assertTrue(took < 1.seconds, "a revision waited $took for the memory read")
            assertNull(workspace.uiBridge.revisions.value.status.residentBytes)

            release.countDown()
            withTimeout(5.seconds) {
                while (true) {
                    workspace.uiBridge.tickNow()
                    if (workspace.uiBridge.revisions.value.status.residentBytes == 42L) break
                    delay(20)
                }
            }
        } finally {
            release.countDown()
            graph.shutdown()
        }
    }
}
