package app.mqttexplorer.ui.tree

import java.util.Locale
import kotlin.math.roundToLong

/** Ages come from monotonic nanos (Review Focus 4); a negative age can only mean "just now". */
object AgeFormat {
    private const val FADE_NANOS = 2_500_000_000.0

    fun format(ageNanos: Long): String {
        val ms = ageNanos.coerceAtLeast(0) / 1_000_000.0
        return when {
            ms < 1_000 -> String.format(Locale.US, "%.1fs", ms / 1_000)
            ms < 60_000 -> "${(ms / 1_000).roundToLong()}s"
            ms < 3_600_000 -> "${(ms / 60_000).roundToLong()}m"
            else -> "${(ms / 3_600_000).roundToLong()}h"
        }
    }

    fun activityAlpha(ageNanos: Long): Float = (1 - ageNanos.coerceAtLeast(0) / FADE_NANOS).coerceIn(0.0, 1.0).toFloat()
}
