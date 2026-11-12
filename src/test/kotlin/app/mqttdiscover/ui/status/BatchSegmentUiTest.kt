package app.mqttdiscover.ui.status

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.mqtt.MqttConnection
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.ClearTarget
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.theme.AppTheme
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BatchSegmentUiTest {
    // The strip never touches the connection; a proxy stands in for it.
    private val conn = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MqttConnection::class.java)) { _, m, _ ->
        if (m.name == "getVersion") MqttVersion.V5 else error("unused")
    } as MqttConnection
    private val target = ClearTarget("1", "prod-eu", Generation(1), conn)

    private fun finished(refused: List<Pair<String, String>> = emptyList()) = ClearBatch.Finished(
        target,
        3,
        3 - refused.size,
        refused,
        emptyList(),
        emptyList(),
        false,
        refused.map { it.first },
    )

    private class Calls {
        var stops = 0
        var retries = 0
        var dismissals = 0
    }

    private fun androidx.compose.ui.test.ComposeUiTest.strip(batch: ClearBatch, retryAllowed: Boolean = true): Calls {
        val c = Calls()
        setContent {
            AppTheme {
                StatusStrip(
                    StatusCounters.ZERO,
                    250,
                    flushed = false,
                    batch = BatchSegment(
                        batch,
                        { c.stops++ },
                        if (retryAllowed) {
                            (
                                {
                                    c.retries++
                                    Unit
                                }
                                )
                        } else {
                            null
                        },
                        { c.dismissals++ },
                    ),
                )
            }
        }
        return c
    }

    @Test
    fun `running shows progress and stop`() = runComposeUiTest {
        val c = strip(ClearBatch.Running(target, 400, 120))
        onNodeWithText("Clearing retained: 120 of 400…").assertExists()
        onNodeWithTag("batch:stop").performClick()
        assertEquals(1, c.stops)
        onNodeWithTag("batch:retry").assertDoesNotExist()
    }

    @Test
    fun `finished with leftovers offers retry and dismiss`() = runComposeUiTest {
        val c = strip(finished(listOf("b" to "Not authorized (0x87)")))
        onNodeWithText("Sent empty retained messages to 2 topics on prod-eu; 1 refused (Not authorized (0x87))").assertExists()
        onNodeWithTag("batch:retry").assertIsEnabled().performClick()
        onNodeWithTag("batch:dismiss").performClick()
        assertEquals(1, c.retries)
        assertEquals(1, c.dismissals)
    }

    @Test
    fun `retry is disabled when not allowed`() = runComposeUiTest {
        strip(finished(listOf("b" to "Not authorized (0x87)")), retryAllowed = false)
        onNodeWithTag("batch:retry").assertIsNotEnabled()
    }

    @Test
    fun `finished without leftovers only dismisses`() = runComposeUiTest {
        strip(finished())
        onNodeWithTag("batch:retry").assertDoesNotExist()
        onNodeWithTag("batch:dismiss").assertExists()
        onNodeWithTag("batch:stop").assertDoesNotExist()
    }
}
