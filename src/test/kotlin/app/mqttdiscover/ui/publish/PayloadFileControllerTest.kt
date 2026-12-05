package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadFiles
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.OperationStatus
import app.mqttdiscover.publisher.PublishOperation
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.workspace.WorkspaceId
import app.mqttdiscover.workspace.WorkspaceIntent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PayloadFileControllerTest {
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

    private inner class Rig(scope: TestScope) {
        val dispatcher = StandardTestDispatcher(scope.testScheduler)
        val sink = NoSink()
        val publisher = PublisherController(
            DraftFactory(limits),
            sink,
            StateOwner(limits, IngressQueue(limits), dispatcher),
            scope.backgroundScope,
            limits,
            compute = dispatcher,
        ).also {
            it.setTarget(PublishTarget("1", "prod", "host", MqttVersion.V5, true, BrokerCapabilities(Qos.EXACTLY_ONCE, true, null)))
        }
        var open = true
        var loadChoice: Path? = null
        var saveChoice: Path? = null
        var suggested: String? = null
        val notices = mutableListOf<String>()
        private var revision = 0L
        val files = PayloadFileController(
            publisher = publisher,
            files = PayloadFiles(io = dispatcher),
            scope = scope.backgroundScope,
            maxBytes = limits.maxPayloadBytes,
            localIntent = { WorkspaceIntent(WorkspaceId("w"), Generation(1), null, ++revision) },
            isCurrent = { open },
            chooseLoad = { loadChoice },
            chooseSave = {
                suggested = it
                saveChoice
            },
            notify = { notices += it },
        )
    }

    private fun file(name: String, bytes: ByteArray) = dir.resolve(name).also { it.writeBytes(bytes) }

    @Test
    fun `a cancelled chooser changes nothing`() = runTest {
        val r = Rig(this)
        val before = r.publisher.draft.value
        r.files.load()
        runCurrent()
        assertEquals(before, r.publisher.draft.value)
        assertTrue(r.notices.isEmpty())
    }

    @Test
    fun `an empty draft takes the file as Hex at once`() = runTest {
        val r = Rig(this)
        r.loadChoice = file("in.bin", byteArrayOf(0, -1))
        r.files.load()
        runCurrent()
        assertEquals("00ff", (r.publisher.draft.value.payload as DraftPayload.Text).text)
        assertNull(r.files.pendingReplace.value)
        assertEquals(0, r.sink.sent)
    }

    @Test
    fun `a draft with a payload asks first, and cancelling keeps it`() = runTest {
        val r = Rig(this)
        r.publisher.edit { it.copy(payload = DraftPayload.Text("keep me", PayloadEncoding.TEXT)) }
        r.loadChoice = file("in.bin", byteArrayOf(1))
        r.files.load()
        runCurrent()
        assertEquals("in.bin", r.files.pendingReplace.value)
        r.files.cancelReplace()
        runCurrent()
        assertEquals("keep me", (r.publisher.draft.value.payload as DraftPayload.Text).text)

        r.files.load()
        runCurrent()
        r.files.confirmReplace()
        runCurrent()
        assertEquals("01", (r.publisher.draft.value.payload as DraftPayload.Text).text)
    }

    @Test
    fun `a load finishing after its tab closed or the draft changed is discarded`() = runTest {
        val r = Rig(this)
        r.publisher.edit { it.copy(payload = DraftPayload.Text("x", PayloadEncoding.TEXT)) }
        r.loadChoice = file("in.bin", byteArrayOf(1))
        r.files.load()
        runCurrent()
        r.publisher.edit { it.copy(payload = DraftPayload.Text("edited meanwhile", PayloadEncoding.TEXT)) }
        r.files.confirmReplace()
        runCurrent()
        assertEquals("edited meanwhile", (r.publisher.draft.value.payload as DraftPayload.Text).text)
        assertEquals(listOf("The draft changed while the file was loading. Nothing was replaced."), r.notices)

        r.publisher.edit { it.copy(payload = DraftPayload.Text("", PayloadEncoding.TEXT)) }
        r.notices.clear()
        r.open = false
        r.files.load()
        runCurrent()
        assertEquals("", (r.publisher.draft.value.payload as DraftPayload.Text).text)
        assertTrue(r.notices.isEmpty())
    }

    @Test
    fun `a file above the message limit is refused with the limit`() = runTest {
        val r = Rig(this)
        r.loadChoice = file("big.bin", ByteArray(limits.maxPayloadBytes + 1))
        r.files.load()
        runCurrent()
        assertEquals(listOf("Payload files are limited to 26,214,400 bytes."), r.notices)
    }

    @Test
    fun `saving writes the original bytes under the topic's last level`() = runTest {
        val r = Rig(this)
        val bytes = byteArrayOf(0, -1, 127)
        val record = MessageRecord(
            1, Generation(1), "plant/press", Instant.EPOCH, 0, Payload.takeOwnership(bytes.copyOf()), 3, Qos.AT_MOST_ONCE, false, null,
        )
        r.saveChoice = dir.resolve("out.bin")
        r.files.saveOriginal(record)
        runCurrent()
        assertEquals("press.bin", r.suggested)
        assertContentEquals(bytes, dir.resolve("out.bin").readBytes())
        assertEquals(listOf("Saved 3 bytes to out.bin."), r.notices)
    }
}
