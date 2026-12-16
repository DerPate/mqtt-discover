package app.mqttdiscover.ui.status

import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.ui.theme.AppTheme
import app.mqttdiscover.update.ReleaseNotice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class StatusStripUiTest {
    private val status = StatusCounters(
        receivedPerSecond = 499.6, processed = 1_661, queuedCount = 0, queuedBytes = 0, ingressLoss = 0,
        payloadsRejected = 0, untrackedDeliveries = 0, residentBytes = 662_600_000, displayLagMs = 180,
    )

    @Test
    fun `status copy matches mockup`() = runDesktopComposeUiTest(width = 2400, height = 40) {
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
    fun `a long notice and the counters that stay fit the strip`() = runDesktopComposeUiTest(width = 1400, height = 40) {
        val notice = "Logging is off: C:\\Users\\someone\\AppData\\Local\\Temp\\mqd-smoke\\Local\\mqtt-discover\\logs isn’t writable."
        setContent {
            AppTheme {
                StatusStrip(status, 250, flushed = true, warnings = listOf(notice))
            }
        }
        val root = onRoot().getBoundsInRoot()
        // Ranked counters may go behind +N more (D44); whatever stays is whole and inside the strip.
        listOf("500 msg/s", "Ingress loss 0").forEach { label ->
            val bounds = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue(bounds.right <= root.right, "$label ends at ${bounds.right}, past the strip at ${root.right}")
        }
        StatusSegments.of(status, 250).filter { it.rank != null }.forEach { seg ->
            onAllNodesWithText(seg.text).fetchSemanticsNodes().forEach { n ->
                assertTrue(with(density) { n.boundsInRoot.right.toDp() } <= root.right, "${seg.text} runs past the strip")
            }
        }
        onNodeWithText(notice).assertIsDisplayed()
    }

    @Test
    fun `no update control without a notice`() = runComposeUiTest {
        setContent { AppTheme { StatusStrip(status, 250, flushed = true) } }
        assertEquals(0, onAllNodesWithTag("update:open").fetchSemanticsNodes().size)
    }

    @Test
    fun `an ordinary and a security update have their own labels`() = runComposeUiTest {
        var notice by mutableStateOf(ReleaseNotice("0.3.0", security = false))
        setContent { AppTheme { StatusStrip(status, 250, flushed = true, updateNotice = notice, onOpenUpdate = {}) } }
        onNodeWithText("Update available · v0.3.0").assertExists()
        notice = ReleaseNotice("0.3.1", security = true)
        onNodeWithText("Security update · v0.3.1").assertExists()
        assertEquals(0, onAllNodesWithText("Update available", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `clicking the update control opens the downloads page`() = runDesktopComposeUiTest(width = 1800, height = 40) {
        var opened = 0
        setContent {
            AppTheme { StatusStrip(status, 250, flushed = true, updateNotice = ReleaseNotice("0.3.0", false), onOpenUpdate = { opened++ }) }
        }
        onNodeWithTag("update:open").performClick()
        onNodeWithTag("update:open").performClick()
        assertEquals(2, opened)
        onNodeWithText("Update available · v0.3.0").assertExists()
    }

    @Test
    fun `the update control sits before the activity indicator and the update interval`() =
        runDesktopComposeUiTest(width = 1800, height = 40) {
            setContent {
                AppTheme { StatusStrip(status, 250, flushed = true, updateNotice = ReleaseNotice("0.3.0", false), onOpenUpdate = {}) }
            }
            val lag = onNodeWithText("Display lag 180 ms").getBoundsInRoot()
            val update = onNodeWithTag("update:open").assertIsDisplayed().getBoundsInRoot()
            val interval = onNodeWithText("Update every 250 ms").getBoundsInRoot()
            assertTrue(lag.right <= update.left && update.right <= interval.left, "lag $lag, update $update, interval $interval")
        }

    @Test
    fun `at 1366 dp counters go behind +N more and the update control stays whole`() = runDesktopComposeUiTest(width = 1366, height = 40) {
        val notice = "Logging is off: /tmp/x isn’t writable."
        setContent {
            AppTheme {
                StatusStrip(
                    status,
                    250,
                    flushed = true,
                    warnings = listOf(notice),
                    export = { Text("Exported 12 records to a.md.") },
                    updateNotice = ReleaseNotice("1.4.0", security = false),
                    onOpenUpdate = {},
                )
            }
        }
        val root = onRoot().getBoundsInRoot()
        onNodeWithText("Update available · v1.4.0").assertIsDisplayed()
        assertFalse(overflows(onNodeWithTag("update:open")), "the update control is shown whole")
        listOf("Exported 12 records to a.md.", "500 msg/s", "Ingress loss 0").forEach { label ->
            val bounds = onNodeWithText(label).assertIsDisplayed().getBoundsInRoot()
            assertTrue(bounds.right <= root.right, "$label ends at ${bounds.right}, past the strip at ${root.right}")
        }
        onNodeWithText("Update every 250 ms").assertDoesNotExist()
        val more = onNodeWithTag("status:more").assertIsDisplayed().getBoundsInRoot()
        assertTrue(more.right <= root.right)
    }

    @Test
    fun `at the minimum width rate, ingress loss and warnings stay`() = runDesktopComposeUiTest(width = 960, height = 40) {
        setContent { AppTheme { StatusStrip(status.copy(ingressLoss = 1_204, evicted = 7), 250, flushed = true) } }
        listOf("500 msg/s", "Ingress loss 1,204", "Evicted 7").forEach { onNodeWithText(it).assertIsDisplayed() }
        onNodeWithText("Update every 250 ms").assertDoesNotExist()
        onNodeWithTag("status:more").assertIsDisplayed()
    }

    @Test
    fun `+N more opens a list of every counter`() = runDesktopComposeUiTest(width = 960, height = 300) {
        setContent { AppTheme { StatusStrip(status, 250, flushed = true) } }
        onNodeWithTag("status:more").performClick()
        onNodeWithTag("status:popover").assertExists()
        StatusSegments.of(status, 250).forEach { seg ->
            assertTrue(onAllNodesWithText(seg.text).fetchSemanticsNodes().isNotEmpty(), "${seg.text} is listed")
        }
        onNodeWithText("Update every 250 ms").assertIsDisplayed()
    }

    @Test
    fun `a wide strip needs no +N more`() = runDesktopComposeUiTest(width = 2400, height = 40) {
        setContent { AppTheme { StatusStrip(status, 250, flushed = true, updateNotice = ReleaseNotice("1.4.0", false)) } }
        onNodeWithTag("status:more").assertDoesNotExist()
        onNodeWithText("Update every 250 ms").assertIsDisplayed()
    }

    @Test
    fun `when no browser starts, the downloads link stays until dismissed and can be clicked again`() =
        runDesktopComposeUiTest(width = 1200, height = 40) {
            var opened = 0
            var dismissed = 0
            setContent {
                AppTheme {
                    LinkNotice(
                        "The downloads page could not be opened. Open it in your browser:",
                        "https://mqtt-discover.dominikbreu.dev/downloads/",
                        onOpen = { opened++ },
                        onDismiss = { dismissed++ },
                    )
                }
            }
            onNodeWithText("The downloads page could not be opened. Open it in your browser:").assertIsDisplayed()
            onNodeWithText("https://mqtt-discover.dominikbreu.dev/downloads/").assertIsDisplayed().performClick()
            onNodeWithText("https://mqtt-discover.dominikbreu.dev/downloads/").performClick()
            assertEquals(2, opened, "each click tries the browser again")
            onNodeWithTag("linknote:dismiss").performClick()
            assertEquals(1, dismissed)
        }

    @Test
    fun `the security label is amber, an ordinary one is not`() = runDesktopComposeUiTest(width = 1800, height = 40) {
        assertEquals(androidx.compose.ui.graphics.Color(0xFFE5A84B), app.mqttdiscover.ui.theme.Tokens.warn)
        var notice by mutableStateOf(ReleaseNotice("0.3.0", security = true))
        setContent { AppTheme { StatusStrip(status, 250, flushed = true, updateNotice = notice) } }
        assertEquals(app.mqttdiscover.ui.theme.Tokens.warn, textColor(onNodeWithTag("update:open")))
        notice = ReleaseNotice("0.3.0", security = false)
        waitForIdle()
        assertEquals(app.mqttdiscover.ui.theme.Tokens.text, textColor(onNodeWithTag("update:open")))
    }

    @Test
    fun `at 1366 dp a long notice keeps a readable width and shows in full on hover`() =
        runDesktopComposeUiTest(width = 1366, height = 120) {
            val notice = "Logging is off: C:\\Users\\someone\\AppData\\Local\\Temp\\mqd-smoke\\Local\\mqtt-discover\\logs isn’t writable."
            setContent {
                AppTheme {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(26.dp)) {
                        StatusStrip(status, 250, flushed = true, warnings = listOf(notice), updateNotice = ReleaseNotice("1.4.0", false))
                    }
                }
            }
            val node = onNodeWithText(notice).assertIsDisplayed()
            val width = node.getBoundsInRoot().let { it.right - it.left }
            assertTrue(width >= 280.dp, "the notice is only $width wide")
            node.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1_000)
            assertEquals(2, onAllNodesWithText(notice).fetchSemanticsNodes().size, "the tooltip repeats the notice")
        }

    @Test
    fun `under overload at 960 dp the export result moves into +N more and nothing overlaps`() =
        runDesktopComposeUiTest(width = 960, height = 300) {
            val overload = status.copy(ingressLoss = 1_204, evicted = 98_765, latestPayloadsDropped = 4_321)
            setContent {
                AppTheme {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(26.dp)) {
                        StatusStrip(
                            overload,
                            250,
                            flushed = true,
                            export = { Text("Exported 12,345 records to plant-line-1-temperature.md.") },
                            updateNotice = ReleaseNotice("1.4.0", false),
                        )
                    }
                }
            }
            val root = onRoot().getBoundsInRoot()
            val shown =
                listOf("500 msg/s", "Ingress loss 1,204", "Evicted 98,765", "Latest payloads dropped 4,321")
                    .map { onNodeWithText(it).assertIsDisplayed().getBoundsInRoot() } +
                    onNodeWithTag("update:open").assertIsDisplayed().getBoundsInRoot()
            val more = onNodeWithTag("status:more").assertIsDisplayed().getBoundsInRoot()
            (shown + more).forEach { assertTrue(it.right <= root.right, "$it runs past the strip at ${root.right}") }
            shown.forEach { assertTrue(it.right <= more.left, "$it overlaps +N more at $more") }
            onNodeWithText("Exported 12,345 records to plant-line-1-temperature.md.").assertDoesNotExist()
            onNodeWithTag("status:more").performClick()
            onNodeWithText("Exported 12,345 records to plant-line-1-temperature.md.").assertExists()
        }

    private fun textColor(node: SemanticsNodeInteraction): androidx.compose.ui.graphics.Color {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().layoutInput.style.color
    }

    /** Whether the text is shown shorter than it is (ellipsized); the paragraph width alone says nothing here. */
    private fun overflows(node: SemanticsNodeInteraction): Boolean {
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().let { it.size.width < kotlin.math.ceil(it.multiParagraph.intrinsics.maxIntrinsicWidth) }
    }
}
