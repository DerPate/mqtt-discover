package app.mqttdiscover.ui.status

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StatusStripUiTest {
    private val status = StatusCounters(
        receivedPerSecond = 499.6, processed = 1_661, queuedCount = 0, queuedBytes = 0, ingressLoss = 0,
        payloadsRejected = 0, untrackedDeliveries = 0, residentBytes = 662_600_000, displayLagMs = 180,
    )

    @Test
    fun `status copy matches mockup`() = runComposeUiTest {
        setContent { AppTheme { StatusStrip(status, 250, flushed = true) } }
        listOf(
            "500 msg/s", "Processed 1,661", "Ingress queue 0 · 0 B", "History 0 msgs · 0 B", "Evicted 0", "Ingress loss 0",
            "App memory 662.6 MB of 4.00 GB", "Display lag 180 ms", "Update every 250 ms",
        ).forEach { onNodeWithText(it).assertExists() }
    }

    @Test
    fun `unknown memory reads n-a`() {
        assertEquals(true, StatusSegments.of(status.copy(residentBytes = null), 250).any { it.text == "App memory n/a" })
    }

    @Test
    fun `ingress loss and rejected payloads use warning color only when non-zero`() {
        val calm = StatusSegments.of(status, 250)
        assertEquals(false, calm.single { it.text.startsWith("Ingress loss") }.warn)
        assertEquals(null, calm.firstOrNull { it.text.startsWith("Payloads not kept") })
        val bad = StatusSegments.of(status.copy(ingressLoss = 1_204, payloadsRejected = 3), 250)
        assertEquals(StatusSegment("Ingress loss 1,204", warn = true), bad.single { it.text.startsWith("Ingress loss") })
        assertEquals(StatusSegment("Payloads not kept 3", warn = true), bad.single { it.text.startsWith("Payloads not kept") })
        assertEquals(1, bad.count { it.warn && it.text.startsWith("Ingress") })
    }

    @Test
    fun `history shows oldest time when present`() {
        val s = StatusSegments.of(
            status.copy(historyCount = 12, historyBytes = 3_400, oldestHistoryAt = java.time.Instant.parse("2026-11-03T08:15:42Z")),
            250,
            java.time.ZoneOffset.UTC,
        )
        assertEquals("History 12 msgs · 3.4 kB · oldest 08:15:42", s.single { it.text.startsWith("History") }.text)
    }

    @Test
    fun `latest payloads dropped shows only when non-zero`() {
        assertEquals(null, StatusSegments.of(status, 250).firstOrNull { it.text.startsWith("Latest payloads dropped") })
        assertEquals(
            StatusSegment("Latest payloads dropped 1,500", warn = true),
            StatusSegments.of(status.copy(latestPayloadsDropped = 1_500), 250).single { it.text.startsWith("Latest payloads dropped") },
        )
    }

    @Test
    fun `a logging warning shows in the status strip`() = runComposeUiTest {
        setContent { AppTheme { StatusStrip(status, 250, flushed = false, warnings = listOf("Logging is off: /x isn’t writable.")) } }
        onNodeWithText("Logging is off: /x isn’t writable.").assertExists()
        assertEquals(
            StatusSegment("Logging is off: /x isn’t writable.", warn = true),
            StatusSegments.of(status, 250, warnings = listOf("Logging is off: /x isn’t writable.")).first(),
        )
    }

    @Test
    fun `a long notice gives way so the counters stay whole`() = runDesktopComposeUiTest(width = 1400, height = 40) {
        val notice = "Logging is off: C:\\Users\\someone\\AppData\\Local\\Temp\\mqd-smoke\\Local\\mqtt-discover\\logs isn’t writable."
        setContent {
            AppTheme {
                StatusStrip(status, 250, flushed = true, warnings = listOf(notice))
            }
        }
        val root = onRoot().getBoundsInRoot()
        listOf("App memory 662.6 MB of 4.00 GB", "Update every 250 ms").forEach { label ->
            val bounds = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue(bounds.right <= root.right, "$label ends at ${bounds.right}, past the strip at ${root.right}")
        }
        onNodeWithText(notice).assertIsDisplayed()
    }
}
