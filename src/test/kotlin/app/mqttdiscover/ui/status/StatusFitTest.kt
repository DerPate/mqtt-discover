package app.mqttdiscover.ui.status

import app.mqttdiscover.runtime.StatusCounters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatusFitTest {
    private val more = { n: Int -> 40 + n }

    @Test
    fun `nothing is hidden when everything fits`() {
        assertEquals(
            emptySet(),
            StatusFit.hidden(listOf(100, 100), listOf(null, 8), fixedWidth = 50, available = 300, gap = 10, moreWidth = more),
        )
    }

    @Test
    fun `the highest rank goes first and makes room for the more button`() {
        // 50 + (10+100) + (10+100) + (10+100) = 380 > 300; without rank 8: 50 + 220 + (10+41) = 321 > 300; without rank 7 too: 50+110+52 = 212.
        val widths = listOf(100, 100, 100)
        assertEquals(setOf(2), StatusFit.hidden(widths, listOf(null, 7, 8), 50, 330, 10, moreWidth = more))
        assertEquals(setOf(1, 2), StatusFit.hidden(widths, listOf(null, 7, 8), 50, 300, 10, moreWidth = more))
    }

    @Test
    fun `an unranked counter is never hidden`() {
        val widths = listOf(100, 100, 100)
        assertEquals(setOf(0, 2), StatusFit.hidden(widths, listOf(6, null, 8), 50, 230, 10, moreWidth = more))
        assertEquals(setOf(0, 2), StatusFit.hidden(widths, listOf(6, null, 8), 50, 10, 10, moreWidth = more))
    }

    @Test
    fun `a moved result always needs the more button`() {
        // 50 + 110 + 110 = 270 fits 300 alone, but the moved entry adds 10 + 41: rank 8 goes.
        assertEquals(setOf(1), StatusFit.hidden(listOf(100, 100), listOf(null, 8), 50, 300, 10, extra = 1, moreWidth = more))
        assertEquals(emptySet(), StatusFit.hidden(listOf(100, 100), listOf(null, 8), 50, 330, 10, extra = 1, moreWidth = more))
    }

    private val calm = StatusCounters.ZERO.copy(receivedPerSecond = 10.0, residentBytes = 1_000)

    @Test
    fun `ranks follow the agreed order and warnings are never ranked`() {
        val prefixes = listOf(
            "Processed", "Ingress queue", "History", "Evicted", "Ingress loss", "App memory", "Display lag", "Update every", "10 msg/s",
        )
        val byPrefix = StatusSegments.of(calm, 250).associate { s -> prefixes.first { s.text.startsWith(it) } to s.rank }
        assertEquals(
            mapOf(
                "10 msg/s" to null, "Processed" to 5, "Ingress queue" to 6, "History" to 4, "Evicted" to 7, "Ingress loss" to null,
                "App memory" to 2, "Display lag" to 3, "Update every" to 8,
            ),
            byPrefix,
        )
        val worst = calm.copy(evicted = 3, ingressLoss = 2, payloadsRejected = 1, latestPayloadsDropped = 1)
        val bad = StatusSegments.of(worst, 250, warnings = listOf("n"))
        assertTrue(bad.filter { it.warn }.all { it.rank == null })
        assertEquals(StatusSegment("Evicted 3", warn = true), bad.single { it.text.startsWith("Evicted") })
    }
}
