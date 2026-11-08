package app.mqttdiscover.ui.publish

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.Qos
import app.mqttdiscover.payload.GutterMode
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.publisher.DraftField
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.publisher.DraftProperties
import app.mqttdiscover.publisher.OriginalReason
import app.mqttdiscover.publisher.PublisherDraft
import app.mqttdiscover.publisher.TextFormat
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PublishPaneUiTest {
    private val prod = PublishTarget("1", "prod-eu", "mqtt.prod-eu.internal", MqttVersion.V5, connected = true, capabilities = null)

    private fun draft(
        text: String = "{}",
        retain: Boolean = false,
        props: DraftProperties = DraftProperties(),
        payload: DraftPayload = DraftPayload.Text(text, TextFormat.JSON),
    ) = PublisherDraft(1, "1", "plant/t", payload, Qos.AT_LEAST_ONCE, retain, props)

    private class Recorder : PublishActions {
        var sends = 0
        val drafts = mutableListOf<PublisherDraft>()
        var current: PublisherDraft? = null
        override fun edit(transform: (PublisherDraft) -> PublisherDraft) {
            drafts += transform(current!!)
        }
        override fun send() {
            sends++
        }
    }

    private fun state(
        d: PublisherDraft = draft(),
        target: PublishTarget? = prod,
        errors: Map<DraftField, String> = emptyMap(),
        canSend: Boolean = true,
        original: ReadOnlyPayload? = null,
        result: ResultLine? = null,
        editRejected: Boolean = false,
    ) = PublishUiState(d, errors, "2 bytes · UTF-8 · QoS 1 → prod-eu", canSend, result, target, original, 1_000_000, editRejected)

    private fun androidx.compose.ui.test.ComposeUiTest.pane(
        s: PublishUiState,
        actions: PublishActions = Recorder().also {
            it.current =
                s.draft
        },
    ) = setContent { AppTheme { Box(Modifier.size(900.dp, 1_200.dp)) { PublishPane(s, actions) } } }

    @Test
    fun `retain hint copy`() = runComposeUiTest {
        var s by mutableStateOf(state(draft(text = "", retain = true)))
        setContent { AppTheme { Box(Modifier.size(900.dp, 1_200.dp)) { PublishPane(s, Recorder()) } } }
        onNodeWithText(
            "Empty retained message: clears the retained value on this exact topic. Child topics and local history are not affected.",
        ).assertExists()
        s = state(draft(text = "", retain = false))
        waitForIdle()
        onNodeWithText("Empty message without retain: an existing retained value on this topic is kept.").assertExists()
        s = state(draft(text = "{}", retain = true))
        waitForIdle()
        onNodeWithText("The broker keeps this as the retained value for this exact topic.").assertExists()
    }

    @Test
    fun `environment banner, summary and result`() = runComposeUiTest {
        pane(state(result = ResultLine("Published to plant/t on prod-eu: PUBACK Success (0x00).", ResultKind.OK)))
        onNodeWithText("Publishing to prod-eu", substring = true).assertExists()
        onNodeWithText("2 bytes · UTF-8 · QoS 1 → prod-eu").assertExists()
        onNodeWithText("Published to plant/t on prod-eu: PUBACK Success (0x00).").assertExists()
    }

    @Test
    fun `mqtt 3 replaces properties with explanation`() = runComposeUiTest {
        pane(state(target = prod.copy(version = MqttVersion.V3_1_1)))
        onNodeWithText(
            "MQTT 5 properties are unavailable on an MQTT 3.1.1 connection. Topic, payload, QoS and retain still work, including clearing a retained message.",
        ).assertExists()
        onNodeWithText("MQTT 5 properties").assertDoesNotExist()
    }

    @Test
    fun `above edit limit shows read-only viewer with banner`() = runComposeUiTest {
        val p = Payload.takeOwnership(ByteArray(25_000_000) { 'x'.code.toByte() })
        val ro = ReadOnlyPayload(p, RowIndex.build(p, 100) { true }!!, GutterMode.BYTE_OFFSETS)
        pane(state(draft(payload = DraftPayload.Original(p, OriginalReason.ABOVE_EDIT_LIMIT)), original = ro))
        onNodeWithText("25.0 MB is above the 1.0 MB edit limit. The original bytes are sent unmodified.").assertExists()
        onAllNodesWithTag("gutter")[0].assertTextEquals("0")
        onNodeWithTag("payload-editor").assertDoesNotExist()
    }

    @Test
    fun `invalid utf8 shows read-only viewer with the agreed banner`() = runComposeUiTest {
        val p = Payload.takeOwnership(byteArrayOf(0x61, 0xFF.toByte()))
        val ro = ReadOnlyPayload(p, RowIndex.build(p, 100) { true }!!, GutterMode.LINE_NUMBERS)
        pane(state(draft(payload = DraftPayload.Original(p, OriginalReason.NOT_UTF8)), original = ro))
        onNodeWithText("This payload isn’t valid UTF-8 text, so it can’t be edited. It is sent unmodified.").assertExists()
    }

    @Test
    fun `copied expiry hint`() = runComposeUiTest {
        pane(state(draft(props = DraftProperties(expiryEnabled = true, expiryText = "42", expiryCopiedFromReceived = true))))
        onNodeWithText(
            "Copied from a received message. The broker may already have reduced it; it is sent as a new interval.",
        ).assertExists()
        onNodeWithText("seconds · not set means no expiry, 0 expires immediately").assertExists()
    }

    @Test
    fun `send disabled while errors exist or disconnected`() = runComposeUiTest {
        val actions = Recorder()
        var s by mutableStateOf(state(errors = mapOf(DraftField.TOPIC to "Enter a topic."), canSend = false))
        actions.current = s.draft
        setContent { AppTheme { Box(Modifier.size(900.dp, 1_200.dp)) { PublishPane(s, actions) } } }
        onNodeWithText("Enter a topic.").assertExists()
        onNodeWithText("Send").performClick()
        assertEquals(0, actions.sends)
        s = state(canSend = true)
        waitForIdle()
        onNodeWithText("Send").performClick()
        assertEquals(1, actions.sends)
    }

    @Test
    fun `editing fields produces new drafts`() = runComposeUiTest {
        val actions = Recorder()
        val s = state(draft(text = ""))
        actions.current = s.draft
        pane(s, actions)
        onNodeWithTag("topic").performTextInput("x")
        assertEquals("xplant/t", actions.drafts.last().topic)
        onNodeWithText("2").performClick()
        assertEquals(Qos.EXACTLY_ONCE, actions.drafts.last().qos, "${actions.drafts}")
        onNodeWithText("Retain", substring = true).performClick()
        assertEquals(true, actions.drafts.last().retain)
    }

    @Test
    fun `a rejected edit shows the editor limit message`() = runComposeUiTest {
        pane(state(editRejected = true))
        onNodeWithText("Payload editing is limited to 1,000,000 UTF-8 bytes.").assertExists()
    }

    @Test
    fun `no limit message without a rejected edit`() = runComposeUiTest {
        pane(state())
        onNodeWithText("Payload editing is limited to 1,000,000 UTF-8 bytes.").assertDoesNotExist()
    }
}
