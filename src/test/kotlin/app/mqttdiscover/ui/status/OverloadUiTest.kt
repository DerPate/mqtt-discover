package app.mqttdiscover.ui.status

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.Generation
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.UiRevision
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.ui.tree.TreePane
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class OverloadUiTest {
    private val lossAt = Instant.parse("2026-11-04T08:15:42Z")
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss").format(lossAt.atZone(ZoneId.systemDefault()))

    private val texts = mapOf(
        "loss" to listOf("Ingress loss 3", "Counts incomplete since $clock: 3 messages were dropped before processing."),
        "rejected" to listOf("Payloads not kept 1"),
        "evicted" to listOf("Evicted 1"),
        "topology" to listOf("Topic limit reached: 1 deliveries to new topics are not shown."),
    )

    private val cases = mapOf(
        "loss" to (StatusCounters.ZERO.copy(ingressLoss = 3, countsIncompleteSince = lossAt) to true),
        "rejected" to (StatusCounters.ZERO.copy(payloadsRejected = 1) to true),
        "evicted" to (StatusCounters.ZERO.copy(evicted = 1) to true),
        "topology" to (StatusCounters.ZERO.copy(untrackedDeliveries = 1) to false),
    )

    @Test
    fun `each overload condition shows its own text and no other`() {
        for ((name, case) in cases) {
            val (status, complete) = case
            runComposeUiTest {
                setContent {
                    AppTheme {
                        Column {
                            Column(Modifier.height(300.dp)) {
                                TreePane(UiRevision(Generation(1), 1, emptyList(), 0, 0, complete, status, null, 0), null, 0, { _, _ ->
                                }, {}, {}, {})
                            }
                            StatusStrip(status, 250, flushed = false)
                        }
                    }
                }
                texts.getValue(name).forEach { onNodeWithText(it).assertExists() }
                (texts - name).values.flatten().forEach { onNodeWithText(it).assertDoesNotExist() }
            }
        }
    }

    @Test
    fun `one dropped message reads singular`() = runComposeUiTest {
        val status = StatusCounters.ZERO.copy(ingressLoss = 1, countsIncompleteSince = lossAt)
        setContent {
            AppTheme { TreePane(UiRevision(Generation(1), 1, emptyList(), 0, 0, true, status, null, 0), null, 0, { _, _ -> }, {}, {}, {}) }
        }
        onNodeWithText("Counts incomplete since $clock: 1 message was dropped before processing.").assertExists()
    }
}
