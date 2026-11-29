package app.mqttdiscover.compare

import app.mqttdiscover.core.grouped
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Clipboard text for **Copy diff** (design §7.7): unified rows under a line naming both reception times. */
object DiffText {
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    fun render(v: CompareView.Ready, zone: ZoneId): String = buildString {
        append("Changes ").append(v.from.clock(zone)).append(" → ").append(v.to.clock(zone))
        if (v.against == CompareAgainst.BASE) append(" (vs base)")
        for (row in v.result.rows) {
            append('\n')
            when (row.kind) {
                DiffKind.SAME -> append("  ").append(row.text)
                DiffKind.REMOVED -> append("- ").append(row.text)
                DiffKind.ADDED -> append("+ ").append(row.text)
                DiffKind.GAP -> append(gapLabel(row.gapLines))
            }
        }
        if (v.result.truncated) append('\n').append(truncatedLabel(v.result))
    }

    /** "… N unchanged lines …" */
    fun gapLabel(lines: Int): String = "… ${lines.grouped()} unchanged ${if (lines == 1) "line" else "lines"} …"

    /** "Showing the first N changes." N counts the changed rows that are shown. */
    fun truncatedLabel(r: DiffResult.Rows): String {
        val n = r.rows.count { it.kind == DiffKind.ADDED || it.kind == DiffKind.REMOVED }
        return "Showing the first ${n.grouped()} ${if (n == 1) "change" else "changes"}."
    }

    private fun Instant.clock(zone: ZoneId): String = clock.format(atZone(zone))
}
