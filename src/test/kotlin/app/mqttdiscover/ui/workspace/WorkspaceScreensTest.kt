package app.mqttdiscover.ui.workspace

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.publisher.PayloadFileChooser
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.workspace.OpenResult
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds

class WorkspaceScreensTest {
    @TempDir lateinit var dir: Path
    private val broker = FakeBroker()

    private fun scene(block: suspend (AppGraph) -> Unit): Unit = runBlocking {
        val graph = AppGraph(
            configFile = dir.resolve("profiles.json"),
            reportPath = null,
            connectionFactory = broker,
            payloadFileChooser = object : PayloadFileChooser {
                override suspend fun chooseLoad(): Path? = null

                override suspend fun chooseSave(suggested: String): Path = dir.resolve("out.bin")
            },
        )
        try {
            graph.workspaces.updateProfiles(listOf("a"))
            block(graph)
        } finally {
            graph.shutdown()
        }
    }

    private fun AppGraph.open(): WorkspaceRuntime = (workspaces.open("a") as OpenResult.Opened).runtime

    private fun AppGraph.openIds() = workspaces.state.value.descriptors.map { it.id }.toSet()

    @Test
    fun `the same workspace gets the same screen state`() = scene { graph ->
        val screens = WorkspaceScreens()
        val a = graph.open()
        assertSame(screens.of(a), screens.of(a))
    }

    @Test
    fun `a closed workspace loses its screen state`() = scene { graph ->
        val screens = WorkspaceScreens()
        val first = graph.open()
        val firstState = screens.of(first)
        repeat(20) {
            val w = graph.workspaces.get(graph.openIds().single()) ?: graph.open()
            screens.of(w)
            graph.workspaces.close(w.id)
            screens.retain(graph.openIds())
            graph.open()
        }
        assertEquals(0, screens.size, "nothing kept for the 20 closed workspaces")
        assertNotSame(firstState, screens.of(graph.workspaces.get(graph.openIds().single())!!))
        assertEquals(1, screens.size)
    }

    // Headless on purpose: composing WorkspaceHost would open the Clear retained DialogWindow, which needs a display.
    @Test
    fun `an open Clear retained dialog survives switching tabs`() = scene { graph ->
        graph.workspaces.updateProfiles(listOf("a", "b"))
        val screens = WorkspaceScreens()
        val a = graph.open()
        a.connect(profile("a"))
        withTimeout(5.seconds) { a.connections.state.first { it is ConnectionState.Connected } }
        broker.last.emit("a/topic", "x")
        withTimeout(5.seconds) { while (a.stateOwner.withState { history.forTopic("a/topic") }.isEmpty()) delay(10) }
        val tree = screens.of(a).tree
        tree.clearRetained(setOf("a/topic"))
        withTimeout(5.seconds) { while (tree.dialog == null) delay(10) }

        val b = (graph.workspaces.open("b") as OpenResult.Opened).runtime
        screens.retain(graph.openIds())
        screens.of(b)
        graph.workspaces.select(a.id)
        screens.retain(graph.openIds())

        assertSame(tree, screens.of(a).tree, "the tab keeps its tree actions")
        assertNotNull(screens.of(a).tree.dialog, "the dialog is still open after coming back to the tab")
    }

    private fun profile(id: String) = EnvironmentProfile(
        id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null, emptyList(),
        security = SecurityMode.NONE,
    )

    @Test
    fun `notices raised before the screen state exists are delivered`() = scene { graph ->
        val w = graph.open()
        val profile = EnvironmentProfile(
            "a", "a", "localhost", 1883, "a", MqttVersion.V5, null, null, null, emptyList(),
            security = SecurityMode.NONE,
        )
        w.connect(profile)
        withTimeout(5.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
        broker.last.emit("a/topic", "x")
        val record = withTimeout(5.seconds) {
            while (w.stateOwner.withState { history.forTopic("a/topic") }.isEmpty()) delay(10)
            w.stateOwner.withState { history.forTopic("a/topic").last() }
        }
        w.publishing.saveOriginal(record)
        delay(300)

        val ui = WorkspaceScreens().of(w)
        withTimeout(5.seconds) { while (ui.notice != "Saved 1 bytes to out.bin.") delay(10) }
    }

    @Test
    fun `clearing the workspace empties the selection and says so`() = scene { graph ->
        val ui = WorkspaceScreens().of(graph.open())
        ui.selection.rightClick("a/topic")
        ui.clearWorkspace()
        assertNull(ui.selection.anchor)
        assertEquals("Workspace cleared. Counters and history start from zero.", ui.notice)
    }
}
