package app.mqttdiscover.compare

import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class DiffTextTest {
    private fun ready(against: CompareAgainst, rows: List<DiffRow>, truncated: Boolean = false) = CompareView.Ready(
        compareRevision = 1,
        against = against,
        from = Instant.parse("2026-11-28T10:43:51Z"),
        to = Instant.parse("2026-11-28T10:44:19Z"),
        formattedJson = true,
        result = DiffResult.Rows(rows, changedLines = 2, identical = false, truncated = truncated, estimatedBytes = 0),
    )

    private val twoHunks = listOf(
        DiffRow(DiffKind.SAME, 3, 3, "  \"press\": \"line-2\","),
        DiffRow(DiffKind.REMOVED, 4, null, "  \"state\": \"running\","),
        DiffRow(DiffKind.ADDED, null, 4, "  \"state\": \"stopped\","),
        DiffRow(DiffKind.GAP, null, null, "", gapLines = 1_204),
        DiffRow(DiffKind.REMOVED, 1_209, null, "  \"faults\": []"),
        DiffRow(DiffKind.ADDED, null, 1_209, "  \"faults\": [\"E-17\"]"),
    )

    @Test
    fun `render of a two-hunk result is unified text`() {
        assertEquals(
            listOf(
                "Changes 10:43:51.000 → 10:44:19.000",
                "    \"press\": \"line-2\",",
                "-   \"state\": \"running\",",
                "+   \"state\": \"stopped\",",
                "… 1,204 unchanged lines …",
                "-   \"faults\": []",
                "+   \"faults\": [\"E-17\"]",
            ).joinToString("\n"),
            DiffText.render(ready(CompareAgainst.PREVIOUS, twoHunks), ZoneOffset.UTC),
        )
    }

    @Test
    fun `base comparisons and truncation are named`() {
        val text = DiffText.render(ready(CompareAgainst.BASE, twoHunks.take(3), truncated = true), ZoneOffset.UTC)
        assertEquals("Changes 10:43:51.000 → 10:44:19.000 (vs base)", text.lines().first())
        assertEquals("Showing the first 2 changes.", text.lines().last())
    }
}
