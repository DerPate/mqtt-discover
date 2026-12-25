package app.mqttdiscover.publisher

import app.mqttdiscover.AppGraph
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.ui.workspace.WorkspaceUiState
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PublishingTest {
    @TempDir lateinit var dir: Path
    private val broker = FakeBroker()
    private val chooser = object : PayloadFileChooser {
        var load: Path? = null
        var save: Path? = null

        override suspend fun chooseLoad() = load

        override suspend fun chooseSave(suggested: String) = save
    }

    private fun profile(id: String) =
        EnvironmentProfile(id, id, "localhost", 1883, id, MqttVersion.V5, null, null, null, emptyList(), security = SecurityMode.NONE)

    private fun scene(block: suspend (AppGraph) -> Unit): Unit = runBlocking {
        val graph = AppGraph(
            configFile = dir.resolve("profiles.json"),
            reportPath = null,
            connectionFactory = broker,
            payloadFileChooser = chooser,
        )
        try {
            block(graph)
        } finally {
            graph.shutdown()
        }
    }

    private suspend fun AppGraph.connected(id: String): WorkspaceRuntime {
        val w = createWorkspace(id)
        w.connect(profile(id))
        withTimeout(5.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
        w.publishing.setTarget(PublishTarget(id, id, "localhost", MqttVersion.V5, connected = true, capabilities = null))
        return w
    }

    private suspend fun waitFor(check: () -> Boolean) = withTimeout(5.seconds) { while (!check()) delay(10) }

    private fun Publishing.write(topic: String, text: String) =
        edit { it.copy(topic = topic, payload = DraftPayload.Text(text, PayloadEncoding.TEXT)) }

    @Test
    fun `editing the draft shows in the state at once`() = scene { graph ->
        val p = graph.createWorkspace("a").publishing
        p.write("a/topic", "hello")
        // No waiting: the editor reads this state while the user types.
        assertEquals("a/topic", p.state.value.draft.topic)
        waitFor { p.state.value.canSend || p.state.value.summary.isNotEmpty() }
    }

    @Test
    fun `loading a payload file asks before replacing, and confirming replaces`() = scene { graph ->
        val p = graph.createWorkspace("a").publishing
        chooser.load = dir.resolve("payload.bin").also { it.writeText("from file") }
        p.write("a/topic", "typed")
        p.loadPayloadFile()
        waitFor { p.state.value.pendingFile == "payload.bin" }
        p.confirmPayloadFile()
        waitFor { p.state.value.pendingFile == null && p.state.value.draft.payload != DraftPayload.Text("typed", PayloadEncoding.TEXT) }
    }

    @Test
    fun `opening Saved messages refreshes them, and closing clears the library`() = scene { graph ->
        val w = graph.connected("a")
        val p = w.publishing
        p.write("a/topic", "kept")
        p.saveDraftAs()
        waitFor { p.namePrompt.value != null }
        p.submitName("Start")
        waitFor { p.namePrompt.value == null }

        p.openLibrary(LibraryMode.SAVED)
        assertEquals(LibraryMode.SAVED, p.state.value.library)
        waitFor { p.savedMessages.value.map { it.title } == listOf("Start") }
        p.closeLibrary()
        assertNull(p.state.value.library)
    }

    @Test
    fun `a recent send loads into the draft and closes the library`() = scene { graph ->
        val p = graph.connected("a").publishing
        p.write("a/topic", "sent")
        waitFor { p.state.value.canSend }
        p.send()
        waitFor { p.recentSends.value.size == 1 }
        p.write("other/topic", "edited")

        p.openLibrary(LibraryMode.RECENT)
        assertTrue(p.loadRecent(p.recentSends.value.single().id))
        assertEquals("a/topic", p.state.value.draft.topic)
        assertNull(p.state.value.library)
        assertFalse(p.loadRecent("999"))
    }

    @Test
    fun `recent sends are this workspace's only`() = scene { graph ->
        val a = graph.connected("a").publishing
        val b = graph.connected("b").publishing
        for ((p, topic) in listOf(a to "a/t", b to "b/t")) {
            p.write(topic, "x")
            waitFor { p.state.value.canSend }
            p.send()
        }
        waitFor { a.recentSends.value.size == 1 && b.recentSends.value.size == 1 }
        assertEquals("a/t", a.recentSends.value.single().title)
        assertEquals("b/t", b.recentSends.value.single().title)
    }

    @Test
    fun `notices reach the workspace's notice line`() = scene { graph ->
        val w = graph.connected("a")
        val ui = WorkspaceUiState(w)
        broker.last.emit("a/topic", "x")
        val record = withTimeout(5.seconds) {
            while (w.stateOwner.withState { history.forTopic("a/topic") }.isEmpty()) delay(10)
            w.stateOwner.withState { history.forTopic("a/topic").last() }
        }
        chooser.save = dir.resolve("out.bin")
        w.publishing.saveOriginal(record)
        waitFor { ui.notice == "Saved 1 bytes to out.bin." }
    }

    @Test
    fun `a second listener for the notices fails instead of taking some of them`() = scene { graph ->
        val p = graph.createWorkspace("a").publishing
        coroutineScope {
            val first = launch(start = CoroutineStart.UNDISPATCHED) { p.notices.collect {} }
            // Without the guard the second listener just waits; a timeout turns that into a failure.
            val second = withTimeoutOrNull(2.seconds) { runCatching { p.notices.first() } }
            assertTrue(second?.exceptionOrNull() is IllegalStateException, "second listener got $second")
            first.cancel()
        }
    }
}
