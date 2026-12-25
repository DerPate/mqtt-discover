package app.mqttdiscover.ui.inspect

import app.mqttdiscover.AppGraph
import app.mqttdiscover.compare.CompareAgainst
import app.mqttdiscover.compare.CompareView
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.mqtt.ConnectionState
import app.mqttdiscover.payload.JsonFolds
import app.mqttdiscover.payload.PayloadView
import app.mqttdiscover.payload.ViewMode
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.testing.FakeBroker
import app.mqttdiscover.testing.FakeMqttConnection
import app.mqttdiscover.workspace.WorkspaceRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class InspectControllerTest {
    @TempDir lateinit var dir: Path
    private val broker = FakeBroker()
    private val copied = CopyOnWriteArrayList<String>()
    private val notices = CopyOnWriteArrayList<String>()
    private val noticeOnUiThread = CopyOnWriteArrayList<Boolean>()
    private val exports = CopyOnWriteArrayList<ExportScope>()
    private var publishShown = 0

    private class Scene(val workspace: WorkspaceRuntime, val transport: FakeMqttConnection, val inspector: InspectController)

    private fun scene(block: suspend CoroutineScope.(Scene) -> Unit): Unit = runBlocking {
        val graph = AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = broker)
        try {
            val w = graph.createWorkspace("w")
            val profile = EnvironmentProfile(
                "w", "w", "localhost", 1883, "w", MqttVersion.V5, null, null, null, emptyList(),
                security = SecurityMode.NONE,
            )
            w.connections.connect(profile)
            withTimeout(5.seconds) { w.connections.state.first { it is ConnectionState.Connected } }
            val inspector = InspectController(
                view = w.view,
                payloadJobs = w.payloadJobs,
                compareJobs = w.compareJobs,
                publishing = w.publishing,
                scope = w.scope,
                showPublish = { publishShown++ },
                openExport = { exports += it },
                saveOriginal = {},
                notify = {
                    noticeOnUiThread += SwingUtilities.isEventDispatchThread()
                    notices += it
                },
                copyText = { copied += it },
            )
            block(Scene(w, broker.last, inspector))
        } finally {
            graph.shutdown()
        }
    }

    private fun CoroutineScope.following(inspector: InspectController): Job = launch { inspector.follow() }

    private suspend fun Scene.messages(count: Long) =
        withTimeout(5.seconds) { workspace.view.revisions.first { it.totalMessages == count } }

    private suspend fun Scene.selected(path: String) {
        workspace.view.select(path)
        withTimeout(5.seconds) { workspace.view.revisions.first { it.selection?.path == path } }
    }

    private suspend fun Scene.payloadReady(revision: (Long) -> Boolean = { true }): PayloadView.Ready = withTimeout(5.seconds) {
        workspace.payloadJobs.view.first { it is PayloadView.Ready && revision(it.selectionRevision) } as PayloadView.Ready
    }

    private suspend fun Scene.comparison(check: (CompareView) -> Boolean): CompareView =
        withTimeout(5.seconds) { workspace.compareJobs.view.first(check) }

    private suspend fun waitFor(check: () -> Boolean) = withTimeout(5.seconds) { while (!check()) delay(10) }

    @Test
    fun `a new topic resets search, mode and folds, and the same topic keeps them`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic")
        s.transport.emit("b/topic")
        s.messages(2)
        s.selected("a/topic")
        waitFor { s.workspace.payloadJobs.view.value is PayloadView.Ready }
        s.inspector.find("needle")
        s.inspector.setMode(ViewMode.RAW)
        s.inspector.folds.folds = JsonFolds.COLLAPSED

        follower.cancelAndJoin()
        val again = following(s.inspector)
        delay(200)
        assertEquals("needle", s.inspector.query)
        assertEquals(ViewMode.RAW, s.inspector.viewMode)
        assertEquals(JsonFolds.COLLAPSED, s.inspector.folds.folds)

        s.selected("b/topic")
        waitFor { s.inspector.viewMode == ViewMode.FORMATTED }
        assertEquals("", s.inspector.query)
        assertEquals(JsonFolds(), s.inspector.folds.folds)
        again.cancel()
    }

    @Test
    fun `the selected message is shown and a newer one replaces it`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic", "first")
        s.messages(1)
        s.selected("a/topic")
        assertEquals("first", s.payloadReady().record.payload!!.copyBytes().decodeToString())
        s.transport.emit("a/topic", "second")
        val next = withTimeout(5.seconds) {
            s.workspace.payloadJobs.view.first {
                it is PayloadView.Ready && it.record.payload!!.copyBytes().decodeToString() == "second"
            }
        }
        assertIs<PayloadView.Ready>(next)
        follower.cancel()
    }

    @Test
    fun `follow restarted shows the current message again`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic")
        s.messages(1)
        s.selected("a/topic")
        s.payloadReady()
        follower.cancelAndJoin()
        s.workspace.payloadJobs.show(null, ViewMode.FORMATTED, 0)
        waitFor { s.workspace.payloadJobs.view.value !is PayloadView.Ready }

        val again = following(s.inspector)
        s.payloadReady()
        again.cancel()
    }

    @Test
    fun `Changes compares with the previous message, or with the base when one is set`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic", "1")
        s.transport.emit("a/topic", "2")
        s.messages(2)
        s.selected("a/topic")
        s.payloadReady()
        s.inspector.setMode(ViewMode.CHANGES)
        s.comparison { it is CompareView.Ready && it.against == CompareAgainst.PREVIOUS }

        val older = s.workspace.view.revisions.value.selection!!.history.last().receiveId
        s.inspector.setBase(older)
        s.comparison { it is CompareView.Ready && it.against == CompareAgainst.BASE }
        follower.cancel()
    }

    @Test
    fun `a new topic while in Changes resets to Formatted and stops comparing`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic", "1")
        s.transport.emit("a/topic", "2")
        s.transport.emit("b/topic", "3")
        s.transport.emit("b/topic", "4")
        s.messages(4)
        s.selected("a/topic")
        s.payloadReady()
        s.inspector.setMode(ViewMode.CHANGES)
        s.comparison { it is CompareView.Ready }

        // Unconfined sees each state the compare jobs publish, so a comparison started for b/topic and stopped
        // right after still shows up.
        val seen = CopyOnWriteArrayList<CompareView>()
        val watcher = launch(Dispatchers.Unconfined) { s.workspace.compareJobs.view.drop(1).collect { seen += it } }
        s.selected("b/topic")
        waitFor { s.inspector.viewMode == ViewMode.FORMATTED }
        s.comparison { it is CompareView.None }
        delay(300)
        watcher.cancel()
        assertEquals(emptyList(), seen.filterNot { it is CompareView.None }, "no comparison for the new topic")
        follower.cancel()
    }

    @Test
    fun `without a follower nothing is decoded`() = scene { s ->
        s.transport.emit("a/topic")
        s.messages(1)
        s.selected("a/topic")
        s.transport.emit("a/topic")
        s.messages(2)
        delay(500)
        assertEquals(PayloadView.None(0), s.workspace.payloadJobs.view.value)
    }

    @Test
    fun `copy topic and copy all go through the clipboard port`() = scene { s ->
        val follower = following(s.inspector)
        s.transport.emit("a/topic", "x")
        s.messages(1)
        s.selected("a/topic")
        s.inspector.copyTopic()
        assertEquals(listOf("a/topic"), copied)
        assertEquals(listOf("Topic copied."), notices)

        s.inspector.copyAll()
        waitFor { notices.size == 2 }
        assertEquals(listOf("a/topic", "x"), copied)
        assertEquals("Copied 1 bytes from the original payload.", notices.last())
        follower.cancel()
    }

    @Test
    fun `copy all reports on the UI thread`() = scene { s ->
        s.transport.emit("a/topic", "x")
        s.messages(1)
        s.selected("a/topic")

        s.inspector.copyAll()
        waitFor { notices.isNotEmpty() }
        assertEquals(listOf(true), noticeOnUiThread)
    }

    @Test
    fun `copy to publisher hands off and shows Publish`() = scene { s ->
        s.transport.emit("a/topic", "x")
        s.messages(1)
        s.selected("a/topic")
        val record = s.workspace.view.revisions.value.selection!!.shown!!
        s.inspector.copyToPublisher(record)
        waitFor { s.workspace.publisher.draft.value.topic == "a/topic" }
        assertEquals(1, publishShown)

        s.inspector.export()
        assertEquals(listOf<ExportScope>(ExportScope.Topic("a/topic")), exports)
    }
}
