package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.PublishOperation
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.SavedMessageStore
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SavedMessagesControllerTest {
    @TempDir
    lateinit var dir: Path

    private val limits = RuntimeLimits()

    private class NoSink : PublishSink {
        var sent = 0
        override val operations = MutableStateFlow<List<PublishOperation>>(emptyList())
        override fun send(draft: PublisherDraft, version: MqttVersion): SendResult {
            sent++
            return SendResult.Blocked("not in this test")
        }
    }

    private inner class Rig(scope: TestScope, profileId: String = "p1") {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val sink = NoSink()
        val store = SavedMessageStore(dir.resolve("saved-messages.json"))
        val publisher = PublisherController(
            DraftFactory(limits),
            sink,
            StateOwner(limits, IngressQueue(limits), dispatcher),
            scope.backgroundScope,
            limits,
            dispatcher,
        ).also {
            it.setTarget(PublishTarget(profileId, "prod", "host", MqttVersion.V5, true, BrokerCapabilities(Qos.EXACTLY_ONCE, true, null)))
        }
        val notices = mutableListOf<String>()
        val saved = SavedMessagesController(
            store,
            publisher,
            scope.backgroundScope,
            profile = { profileId to "prod" },
            notify = { notices += it },
            io = dispatcher,
        )
    }

    @Test
    fun `save, rename, load and delete stay with their profile and never send`() = runTest {
        val r = Rig(this)
        val users = listOf(UserProperty("k", "2"), UserProperty("k", "1"))
        r.publisher.edit {
            it.copy(
                topic = "plant/cmd",
                payload = DraftPayload.Text("00 ff", PayloadEncoding.HEX),
                qos = Qos.EXACTLY_ONCE,
                properties = DraftProperties(userProperties = users),
            )
        }
        r.saved.openSave()
        r.saved.submit("Start")
        runCurrent()
        assertNull(r.saved.prompt.value)
        assertEquals(listOf("Message saved for prod."), r.notices)
        val id = r.saved.messages.value.single().id

        r.saved.openSave()
        r.saved.submit("Start")
        runCurrent()
        assertEquals("A saved message already has this name.", r.saved.prompt.value?.error)
        r.saved.cancel()

        r.saved.openRename(id, "Start")
        r.saved.submit("Start line 2")
        runCurrent()
        assertEquals(listOf("Start line 2"), r.saved.messages.value.map { it.title })

        r.publisher.edit { it.copy(topic = "other", payload = DraftPayload.Text("x", PayloadEncoding.TEXT)) }
        r.saved.load(id)
        runCurrent()
        val d = r.publisher.draft.value
        assertEquals("plant/cmd", d.topic)
        assertEquals(DraftPayload.Text("00ff", PayloadEncoding.HEX, limits.editLimitBytes), d.payload)
        assertEquals(users, d.properties.userProperties)
        assertEquals(0, r.sink.sent)

        val other = Rig(this, profileId = "p2")
        runCurrent()
        assertEquals(emptyList(), other.saved.messages.value)

        r.saved.delete(id)
        runCurrent()
        assertEquals(emptyList(), r.saved.messages.value)
    }

    @Test
    fun `an invalid or view-only payload cannot be saved`() = runTest {
        val r = Rig(this)
        r.publisher.edit { it.copy(topic = "t", payload = DraftPayload.Text("0", PayloadEncoding.HEX)) }
        r.saved.openSave()
        r.saved.submit("Broken")
        runCurrent()
        assertEquals("Only a valid payload within the edit limit can be saved.", r.saved.prompt.value?.error)
    }
}
