package app.mqttdiscover.export

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class ExportNamesTest {
    private val now = Instant.parse("2026-11-28T10:44:00Z")

    @Test
    fun `topic path becomes a file name with the export time`() {
        assertEquals(
            "plant_line-2_press-2026-11-28T10-44Z.jsonl",
            ExportNames.defaultFileName(ExportScope.Topic("plant/line-2/press"), ExportMode.SCRIPTS, "staging", now),
        )
    }

    @Test
    fun `sharing mode is prefixed with the profile name`() {
        assertEquals(
            "staging-plant_line-2_press-2026-11-28T10-44Z.jsonl",
            ExportNames.defaultFileName(ExportScope.Subtree("plant/line-2/press"), ExportMode.SHARING, "staging", now),
        )
    }

    @Test
    fun `readable sharing mode ends in md`() {
        assertEquals(
            "staging-plant_line-2_press-2026-11-28T10-44Z.md",
            ExportNames.defaultFileName(ExportScope.Subtree("plant/line-2/press"), ExportMode.SHARING_MARKDOWN, "staging", now),
        )
    }

    @Test
    fun `characters that are not allowed in file names are replaced`() {
        assertEquals(
            "a_b_c_d_-2026-11-28T10-44Z.jsonl",
            ExportNames.defaultFileName(ExportScope.Topic("a:b?c*d\u0001"), ExportMode.SCRIPTS, null, now),
        )
        assertEquals(
            "pro_d-x-2026-11-28T10-44Z.jsonl",
            ExportNames.defaultFileName(ExportScope.Topic("x"), ExportMode.SHARING, "pro/d", now),
        )
    }
}
