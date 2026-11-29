package app.mqttdiscover.compare

/** Input and output budgets of [TextDiff] (design §5.3); the input budgets bound the library's runtime. */
data class DiffLimits(
    val maxLinesPerSide: Int = 50_000,
    val maxBytesPerSide: Int = 16_000_000,
    val maxLineLength: Int = 10_000,
    val maxOutputRows: Int = 20_000,
    val maxOutputBytes: Int = 8_388_608,
    val context: Int = 3,
)

enum class DiffKind { SAME, ADDED, REMOVED, GAP }

/** One unified-diff row. Line numbers are 1-based; a [DiffKind.GAP] row has empty text and [gapLines] collapsed lines. */
data class DiffRow(val kind: DiffKind, val leftLine: Int?, val rightLine: Int?, val text: String, val gapLines: Int = 0)

sealed interface DiffResult {
    data class Rows(
        val rows: List<DiffRow>,
        /** Per change, the larger of its removed and added line counts, summed. */
        val changedLines: Int,
        val identical: Boolean,
        /** Output stopped at [DiffLimits.maxOutputRows] or [DiffLimits.maxOutputBytes]. */
        val truncated: Boolean,
        /** Estimated heap size of [rows], for the payload ledger. */
        val estimatedBytes: Long,
    ) : DiffResult

    data class Declined(val reason: String) : DiffResult

    data object Cancelled : DiffResult
}
