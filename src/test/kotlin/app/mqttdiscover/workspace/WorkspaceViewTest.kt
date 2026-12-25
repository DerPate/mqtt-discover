package app.mqttdiscover.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.FakeMqttConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** With the periodic flush at its 1 s maximum, only a view command's own refresh can publish within [FAST]. */
class WorkspaceViewTest {
    @TempDir lateinit var dir: Path
    private val broker = FakeBroker()

    private fun graph() = AppGraph(
        limits = RuntimeLimits(flushIntervalMs = 1000),
        configFile = dir.resolve("profiles.json"),
        reportPath = null,
        connectionFactory = broker,
    )

    private suspend fun connect(workspace: WorkspaceRuntime): FakeMqttConnection {
        val id = workspace.profileId
        val profile =
            EnvironmentProfile(id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null, emptyList(), security = SecurityMode.NONE)
        workspace.connections.connect(profile)
        withTimeout(5.seconds) { workspace.connections.state.first { it is ConnectionState.Connected } }
        return broker.last
    }

    private suspend fun WorkspaceView.within(fast: Long = FAST, check: (UiRevision) -> Boolean) {
        withTimeout(fast) { revisions.first(check) }
    }

    private fun scenario(block: suspend (WorkspaceView, FakeMqttConnection) -> Unit): Unit = runBlocking {
        val graph = graph()
        try {
            val workspace = graph.createWorkspace("w")
            val transport = connect(workspace)
            block(workspace.view, transport)
        } finally {
            graph.shutdown()
        }
    }

    @Test
    fun `select publishes the selection without waiting for the next tick`() = scenario { view, transport ->
        transport.emit("a/topic")
        view.within(5_000) { it.totalMessages == 1L }
        view.select("a/topic")
        view.within { it.selection?.path == "a/topic" }
    }

    @Test
    fun `expanding, collapsing and the topic query republish at once`() = scenario { view, transport ->
        transport.emit("a/b/c")
        view.within(5_000) { it.totalMessages == 1L }
        view.setExpanded("a", true)
        view.within { rev -> rev.rows.any { it.path == "a/b" } }
        view.collapseAll()
        view.within { rev -> rev.rows.map { it.path } == listOf("a") }
        view.setTopicQuery("c")
        view.within { it.topicQuery.text == "c" }
    }

    @Test
    fun `pin and base republish at once`() = scenario { view, transport ->
        transport.emit("a/topic", "1")
        transport.emit("a/topic", "2")
        view.within(5_000) { it.totalMessages == 2L }
        view.select("a/topic")
        view.within { it.selection?.history?.size == 2 }
        val older = view.revisions.value.selection!!.history.last().receiveId
        view.pin(older)
        view.within { it.selection?.pinned == true }
        view.followLatest()
        view.within { it.selection?.pinned == false }
        view.setBase(older)
        view.within { it.selection?.base != null }
        view.clearBase()
        view.within { it.selection?.base == null }
    }

    private companion object {
        const val FAST = 300L
    }
}
