package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.core.UserProperty
import app.mqttdiscover.mqtt.BrokerCapabilities
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.publisher.CorrelationEncoding
import app.mqttdiscover.publisher.DraftFactory
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftValidator
import app.mqttdiscover.publisher.OperationStatus
import app.mqttdiscover.publisher.OriginalReason
import app.mqttdiscover.publisher.PublishOperation
import app.mqttdiscover.publisher.PublishRecall
import app.mqttdiscover.publisher.PublishSink
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.RecallPool
import app.mqttdiscover.publisher.SendResult
import app.mqttdiscover.publisher.TextFormat
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import app.mqttdiscover.workspace.WorkspaceId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PublisherControllerTest {
    private val limits = RuntimeLimits()

    private class Sink : PublishSink {
        val sent = mutableListOf<Pair<PublisherDraft, MqttVersion>>()
        var result: (PublisherDraft) -> SendResult = { d -> SendResult.Started(op(d, OperationStatus.Sending)) }
        override val operations = MutableStateFlow<List<PublishOperation>>(emptyList())
        override fun send(draft: PublisherDraft, version: MqttVersion): SendResult {
            sent += draft to version
            return result(draft).also { r -> if (r is SendResult.Started) operations.value = listOf(r.op) + operations.value }
        }
    }

    private class Rig(val c: PublisherController, val sink: Sink, val owner: StateOwner)

    private val prod =
        PublishTarget(
            "1",
            "prod-eu",
            "mqtt.prod-eu.internal",
            MqttVersion.V5,
            connected = true,
            capabilities = BrokerCapabilities(Qos.EXACTLY_ONCE, true, null),
        )

    private fun TestScope.rig(target: PublishTarget? = prod): Rig {
        val d = StandardTestDispatcher(testScheduler)
        val owner = StateOwner(limits, IngressQueue(limits), d)
        val sink = Sink()
        val c = PublisherController(DraftFactory(limits), sink, owner, backgroundScope, limits, compute = d)
        c.setTarget(target)
        runCurrent()
        return Rig(c, sink, owner)
    }

    private fun record(bytes: ByteArray) = MessageRecord(
        1,
        Generation(
            1,
        ),
        "plant/t", Instant.EPOCH, 0, Payload.takeOwnership(bytes), bytes.size, Qos.AT_LEAST_ONCE, true, null,
    )

    @Test
    fun `summary line`() = runTest {
        val r = rig()
        r.c.edit {
            it.copy(topic = "t", payload = DraftPayload.Text("x".repeat(412), TextFormat.TEXT), qos = Qos.AT_LEAST_ONCE, retain = true)
        }
        runCurrent()
        assertEquals("412 bytes · UTF-8 · QoS 1 · retain → prod-eu", r.c.summary.value)
        r.c.copyFrom(record(ByteArray(25_000_000) { 'x'.code.toByte() }))
        runCurrent()
        assertEquals("25,000,000 bytes · original bytes, unmodified · QoS 1 → prod-eu", r.c.summary.value)
        r.c.setTarget(prod.copy(connected = false))
        runCurrent()
        assertEquals("25,000,000 bytes · original bytes, unmodified · QoS 1 → prod-eu · not connected", r.c.summary.value)
    }

    @Test
    fun `send disabled while errors exist or disconnected`() = runTest {
        val r = rig()
        runCurrent()
        assertEquals("Enter a topic.", r.c.errors.value[DraftField.TOPIC])
        assertEquals(false, r.c.canSend.value)
        r.c.send()
        runCurrent()
        assertTrue(r.sink.sent.isEmpty())
        r.c.edit { it.copy(topic = "t/1") }
        runCurrent()
        assertEquals(true, r.c.canSend.value)
        r.c.setTarget(prod.copy(connected = false))
        runCurrent()
        assertEquals(false, r.c.canSend.value)
        r.c.setTarget(prod)
        runCurrent()
        r.c.send()
        runCurrent()
        assertEquals("t/1", r.sink.sent.single().first.topic)
        assertEquals(ResultLine("Sending 0 bytes to t/1 on prod-eu…", ResultKind.BUSY), r.c.result.value)
    }

    @Test
    fun `blocked send shows its message`() = runTest {
        val r = rig()
        r.sink.result = { SendResult.Blocked("Wait for earlier messages to finish sending (8 in progress).") }
        r.c.edit { it.copy(topic = "t/1") }
        runCurrent()
        r.c.send()
        runCurrent()
        assertEquals(ResultLine("Wait for earlier messages to finish sending (8 in progress).", ResultKind.ERR), r.c.result.value)
    }

    @Test
    fun `result follows the operation outcome`() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "t/1") }
        runCurrent()
        r.c.send()
        runCurrent()
        val op = r.sink.operations.value.single()
        r.sink.operations.value = listOf(op.copy(status = OperationStatus.Done("Published to t/1 on prod-eu: PUBACK Success (0x00).")))
        runCurrent()
        assertEquals(ResultLine("Published to t/1 on prod-eu: PUBACK Success (0x00).", ResultKind.OK), r.c.result.value)
    }

    @Test
    fun `workspace reset discards the draft`() = runTest {
        val r = rig()
        r.c.copyFrom(record(ByteArray(2_000_000) { 'x'.code.toByte() }))
        runCurrent()
        assertIs<DraftPayload.Original>(r.c.draft.value.payload)
        assertEquals(2_000_000, r.owner.withState { ledger.bytesHeldOnlyBy(Holder.DRAFT) })
        r.c.resetWorkspace()
        runCurrent()
        assertEquals("", r.c.draft.value.topic)
        assertEquals(DraftPayload.Text("", TextFormat.JSON), r.c.draft.value.payload)
        assertEquals(0, r.owner.withState { ledger.usedBytes })
        assertEquals(null, r.c.result.value)
    }

    @Test
    fun `environment switch during a send keeps the unknown outcome visible`() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "t/1") }
        runCurrent()
        r.c.send()
        runCurrent()
        val op = r.sink.operations.value.single()
        r.c.resetWorkspace()
        r.c.setTarget(prod.copy(profileId = "2", profileName = "staging"))
        runCurrent()
        assertEquals("", r.c.draft.value.topic)
        val unknown = "Outcome unknown: the connection to prod-eu closed while sending. The message was not resent to staging."
        r.sink.operations.value = listOf(op.copy(status = OperationStatus.Unknown(unknown)))
        runCurrent()
        assertEquals(ResultLine(unknown, ResultKind.ERR), r.c.result.value)
    }

    @Test
    fun `copy and retained clear prepare drafts for the active profile and send nothing`() = runTest {
        val r = rig()
        r.c.prepareRetainedClear("plant/t")
        runCurrent()
        assertEquals("1", r.c.draft.value.profileId)
        assertEquals(true, r.c.draft.value.retain)
        assertTrue(r.sink.sent.isEmpty())
        r.c.copyFrom(record("{}".encodeToByteArray()))
        runCurrent()
        assertEquals(false, r.c.draft.value.retain)
        assertTrue(r.sink.sent.isEmpty())
    }

    @Test
    fun `original payload gets a read-only view`() = runTest {
        val r = rig()
        r.c.copyFrom(record(byteArrayOf(0x61, 0xFF.toByte())))
        runCurrent()
        val v = r.c.original.value!!
        assertEquals(1, v.index.rowCount)
        r.c.edit { it.copy(payload = DraftPayload.Text("", TextFormat.JSON)) }
        runCurrent()
        assertEquals(null, r.c.original.value)
        assertEquals(0, r.owner.withState { ledger.usedBytes })
    }

    private fun recordOn(topic: String, text: String) = record(text.encodeToByteArray()).copy(topic = topic)

    @Test
    fun `copy runs on the compute dispatcher, not inline`() = runTest {
        val r = rig()
        val before = r.c.draft.value
        r.c.copyFrom(recordOn("plant/a", "{}"))
        assertEquals(before, r.c.draft.value)
        runCurrent()
        assertEquals("plant/a", r.c.draft.value.topic)
        assertEquals("1", r.c.draft.value.profileId)
    }

    @Test
    fun `a later copy wins over a queued one`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.copyFrom(recordOn("plant/b", "{}"))
        runCurrent()
        assertEquals("plant/b", r.c.draft.value.topic)
    }

    @Test
    fun `an edit after copy discards the queued copy`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.edit { it.copy(topic = "mine") }
        runCurrent()
        assertEquals("mine", r.c.draft.value.topic)
    }

    @Test
    fun `workspace reset or retained clear discards the queued copy`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.resetWorkspace()
        runCurrent()
        assertEquals("", r.c.draft.value.topic)
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.prepareRetainedClear("plant/c")
        runCurrent()
        assertEquals("plant/c", r.c.draft.value.topic)
    }

    @Test
    fun `copying to the editor opens small binary messages in Hex and keeps large messages original`() = runTest {
        val r = rig()
        r.c.copyFrom(record(byteArrayOf(0, -1)), editBinary = true)
        runCurrent()
        assertEquals(DraftPayload.Text("00ff", PayloadEncoding.HEX), r.c.draft.value.payload)
        r.c.copyFrom(record(ByteArray(1_000_001)), editBinary = true)
        runCurrent()
        assertIs<DraftPayload.Original>(r.c.draft.value.payload)
        assertTrue(r.sink.sent.isEmpty())
    }

    @Test
    fun `an environment switch discards the queued copy`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.setTarget(prod.copy(profileId = "2", profileName = "staging"))
        runCurrent()
        assertEquals("2", r.c.draft.value.profileId)
        assertEquals("", r.c.draft.value.topic)
    }

    @Test
    fun `a display update of the same profile neither drops nor redirects a queued copy`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/a", "{}"))
        r.c.setTarget(prod.copy(host = "edited.example", profileName = "renamed"))
        runCurrent()
        assertEquals("plant/a", r.c.draft.value.topic)
        assertEquals("1", r.c.draft.value.profileId)
    }

    @Test
    fun `accepted sends are recalled, blocked ones are not, and loading one never sends`() = runTest {
        val pool = RecallPool(AppResourceBudget(limits))
        val recall = PublishRecall(pool, WorkspaceId("w"))
        val d = StandardTestDispatcher(testScheduler)
        val sink = Sink()
        val c =
            PublisherController(DraftFactory(limits), sink, StateOwner(limits, IngressQueue(limits), d), backgroundScope, limits, d, recall)
        c.setTarget(prod)
        runCurrent()
        c.edit { it.copy(topic = "a/b", payload = DraftPayload.Text("on", PayloadEncoding.TEXT), qos = Qos.EXACTLY_ONCE) }
        runCurrent()
        c.send()
        runCurrent()
        val sent = recall.entries().single()
        assertEquals("a/b", sent.topic)

        sink.result = { SendResult.Blocked("blocked") }
        c.send()
        runCurrent()
        assertEquals(1, recall.entries().size)

        c.edit { it.copy(topic = "other", payload = DraftPayload.Text("changed", PayloadEncoding.TEXT)) }
        c.setTarget(prod.copy(profileId = "2", profileName = "staging"))
        runCurrent()
        assertTrue(c.loadDraft(sent.draft!!, c.payloadTicket))
        runCurrent()
        assertEquals("a/b", c.draft.value.topic)
        assertEquals(Qos.EXACTLY_ONCE, c.draft.value.qos)
        assertEquals("2", c.draft.value.profileId, "the current destination, not the recalled one")
        assertEquals(2, sink.sent.size, "only the two Send calls")
    }

    @Test
    fun `only a draft with content counts as dirty`() = runTest {
        val r = rig()
        assertFalse(r.c.isDirty)
        r.c.edit { it.copy(topic = "t") }
        assertTrue(r.c.isDirty)
    }

    @Test
    fun `editor text and conversions are reserved, and a refused one keeps the previous draft`() = runTest {
        val budget = AppResourceBudget(RuntimeLimits(transientBudgetBytes = 100))
        val d = StandardTestDispatcher(testScheduler)
        val c =
            PublisherController(
                DraftFactory(limits),
                Sink(),
                StateOwner(limits, IngressQueue(limits), d),
                backgroundScope,
                limits,
                d,
                budget = budget,
            )
        c.setTarget(prod)
        runCurrent()
        c.edit { it.copy(topic = "t", payload = DraftPayload.Text("x".repeat(50), PayloadEncoding.TEXT)) }
        assertEquals(100L, budget.used(ResourceKind.TRANSIENT_BYTES), "UTF-16 editor text")
        val before = c.draft.value
        c.edit { it.copy(payload = DraftPayload.Text("x".repeat(51), PayloadEncoding.TEXT)) }
        assertTrue(c.editRejected.value)
        assertEquals(before, c.draft.value)

        c.switchEncoding(PayloadEncoding.HEX)
        runCurrent()
        assertEquals("There isn’t enough memory to convert this payload right now.", c.conversionError.value)
        assertEquals(before, c.draft.value)

        c.edit { it.copy(payload = DraftPayload.Text("", PayloadEncoding.TEXT)) }
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }

    @Test
    fun staleFileLoadAfterDraftEditDoesNotReplaceDraft() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "t", payload = DraftPayload.Text("before", PayloadEncoding.TEXT)) }
        val ticket = r.c.payloadTicket
        r.c.edit { it.copy(payload = DraftPayload.Text("typed while the chooser was open", PayloadEncoding.TEXT)) }
        val draftBeforeCompletion = r.c.draft.value
        assertFalse(r.c.replacePayload(Payload.takeOwnership(byteArrayOf(1, 2)), PayloadEncoding.HEX, ticket))
        runCurrent()
        val draftAfterCompletion = r.c.draft.value
        assertEquals(draftBeforeCompletion, draftAfterCompletion)
        assertEquals(0, r.sink.sent.size)
    }

    @Test
    fun `a loaded file opens as Hex text, or as original bytes above the edit limit, and is never sent`() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "t", qos = Qos.EXACTLY_ONCE) }
        assertTrue(r.c.replacePayload(Payload.takeOwnership(byteArrayOf(0, -1, 127)), PayloadEncoding.HEX, r.c.payloadTicket))
        runCurrent()
        assertEquals(DraftPayload.Text("00ff7f", PayloadEncoding.HEX, limits.editLimitBytes), r.c.draft.value.payload)
        assertEquals(Qos.EXACTLY_ONCE, r.c.draft.value.qos, "only the payload is replaced")
        assertEquals(3, r.c.decodedBytes.value)

        val big = Payload.takeOwnership(ByteArray(limits.editLimitBytes + 1))
        assertTrue(r.c.replacePayload(big, PayloadEncoding.HEX, r.c.payloadTicket))
        runCurrent()
        val original = assertIs<DraftPayload.Original>(r.c.draft.value.payload)
        assertSame(big, original.payload)
        assertEquals(OriginalReason.ABOVE_EDIT_LIMIT, original.reason)
        assertEquals(0, r.sink.sent.size)
    }

    @Test
    fun `the read-only payload is wrapped at the width of its pane`() = runTest {
        val r = rig()
        val big = Payload.takeOwnership(ByteArray(limits.editLimitBytes + 1) { 'x'.code.toByte() })
        assertTrue(r.c.replacePayload(big, PayloadEncoding.HEX, r.c.payloadTicket))
        runCurrent()
        assertEquals(100, r.c.original.value!!.index.wrapColumns)
        r.c.originalRows.wrap(RowWrap(209, 40))
        testScheduler.advanceTimeBy(1_000)
        runCurrent()
        assertEquals(200, r.c.original.value!!.index.wrapColumns)
        assertSame(big, r.c.original.value!!.src)
    }

    @Test
    fun invalidNewEncodingDisablesSendWithoutReusingOldBytes() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "t", payload = DraftPayload.Text("00 ff", PayloadEncoding.HEX)) }
        runCurrent()
        assertTrue(r.c.canSend.value)
        r.c.send() // Queued validation of the old revision must also lose to the edit.
        r.c.edit { it.copy(payload = DraftPayload.Text("00 f", PayloadEncoding.HEX)) }
        assertFalse(r.c.canSend.value)
        r.c.send()
        runCurrent()
        assertTrue(DraftField.PAYLOAD in r.c.errors.value)
        assertFalse(r.c.canSend.value)
        assertTrue(r.sink.sent.isEmpty())
    }

    @Test
    fun `conversion preserves binary payload properties and leaves an unrepresentable draft untouched`() = runTest {
        val r = rig()
        r.c.copyFrom(record(byteArrayOf(0, -1, 127)))
        runCurrent()
        val users = listOf(UserProperty("k", "1"), UserProperty("k", "2"))
        r.c.edit {
            it.copy(
                properties = it.properties.copy(
                    userProperties = users,
                    correlationText = "/w==",
                    correlationEncoding = CorrelationEncoding.BASE64,
                ),
            )
        }
        r.c.switchEncoding(PayloadEncoding.HEX)
        runCurrent()
        assertEquals("00ff7f", r.c.text())
        val before = r.c.draft.value
        r.c.switchEncoding(PayloadEncoding.TEXT)
        runCurrent()
        assertEquals(before, r.c.draft.value)
        r.c.switchEncoding(PayloadEncoding.BASE64)
        runCurrent()
        assertEquals("AP9/", r.c.text())
        assertTrue(r.c.summary.value.startsWith("3 bytes"))
        assertTrue(r.sink.sent.isEmpty())
        r.c.send()
        runCurrent()
        val (draft, version) = r.sink.sent.single()
        val request = DraftValidator.toRequest(draft, version)
        assertContentEquals(byteArrayOf(0, -1, 127), request.payload.copyBytes())
        assertEquals(users, request.properties!!.userProperties)
        assertContentEquals(byteArrayOf(-1), request.properties.correlationData!!.copyBytes())
    }

    @Test
    fun `a newer edit wins over queued representation conversion`() = runTest {
        val r = rig()
        r.c.setText("abc")
        r.c.switchEncoding(PayloadEncoding.HEX)
        r.c.setText("xyz")
        runCurrent()
        assertEquals(DraftPayload.Text("xyz", TextFormat.TEXT), r.c.draft.value.payload)
    }

    @Test
    fun `choosing the current representation cancels a pending switch`() = runTest {
        val r = rig()
        r.c.setText("abc")
        r.c.switchEncoding(PayloadEncoding.HEX)
        r.c.switchEncoding(PayloadEncoding.TEXT)
        runCurrent()
        assertEquals(DraftPayload.Text("abc", TextFormat.TEXT), r.c.draft.value.payload)
    }

    private fun PublisherController.setText(text: String) = edit { it.copy(payload = DraftPayload.Text(text, TextFormat.TEXT)) }

    private fun PublisherController.text() = (draft.value.payload as DraftPayload.Text).text

    @Test
    fun `text at exactly the edit limit is accepted, one byte more is rejected`() = runTest {
        val r = rig()
        val atLimit = "a".repeat(1_000_000)
        r.c.setText(atLimit)
        assertEquals(atLimit, r.c.text())
        assertEquals(false, r.c.editRejected.value)
        val revision = r.c.draft.value.revision
        r.c.setText(atLimit + "b")
        assertEquals(atLimit, r.c.text())
        assertEquals(revision, r.c.draft.value.revision)
        assertEquals(true, r.c.editRejected.value)
    }

    @Test
    fun `multibyte text is limited by encoded bytes, never truncated`() = runTest {
        val r = rig()
        val base = "a".repeat(999_998)
        r.c.setText(base)
        r.c.setText(base + "ä") // 2 bytes: exactly 1,000,000
        assertEquals(base + "ä", r.c.text())
        r.c.setText(base + "🚀") // 4 bytes: over, rejected as a whole
        assertEquals(base + "ä", r.c.text())
        assertEquals(true, r.c.editRejected.value)
    }

    @Test
    fun `an oversized paste over a selection keeps the previous text, and a later edit clears the notice`() = runTest {
        val r = rig()
        r.c.setText("{\"a\":1}")
        r.c.setText("{\"a\":" + "9".repeat(2_000_000) + "}")
        assertEquals("{\"a\":1}", r.c.text())
        assertEquals(true, r.c.editRejected.value)
        r.c.setText("{\"a\":}")
        assertEquals("{\"a\":}", r.c.text())
        assertEquals(false, r.c.editRejected.value)
    }

    @Test
    fun `edits of other fields are not affected by the payload limit`() = runTest {
        val r = rig()
        r.c.edit { it.copy(topic = "x") }
        assertEquals("x", r.c.draft.value.topic)
        assertEquals(false, r.c.editRejected.value)
    }

    @Test
    fun `copied zero-byte and binary payloads keep their bytes`() = runTest {
        val r = rig()
        r.c.copyFrom(recordOn("plant/z", ""))
        runCurrent()
        assertEquals(DraftPayload.Text("", TextFormat.JSON), r.c.draft.value.payload)
        r.c.copyFrom(record(byteArrayOf(0x61, 0xFF.toByte())))
        runCurrent()
        assertIs<DraftPayload.Original>(r.c.draft.value.payload)
    }
}

private var nextOp = 0L

private fun op(d: PublisherDraft, status: OperationStatus) = PublishOperation(
    ++nextOp, d.profileId, "prod-eu",
    Generation(
        1,
    ),
    d.topic, app.mqttdiscover.publisher.DraftValidator.encodedPayloadBytes(d), d.qos, d.retain, status,
)
