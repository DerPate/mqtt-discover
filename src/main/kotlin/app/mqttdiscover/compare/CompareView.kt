package app.mqttdiscover.compare

import java.time.Instant

enum class CompareAgainst { PREVIOUS, BASE }

/** What the Changes view shows for one compare revision; produced off the UI thread by [CompareJobs]. */
sealed interface CompareView {
    val compareRevision: Long

    data class None(override val compareRevision: Long) : CompareView
    data class Loading(override val compareRevision: Long) : CompareView

    /** "No earlier message in history to compare with." */
    data class NoPredecessor(override val compareRevision: Long) : CompareView

    /** "This is the base." */
    data class SameAsBase(override val compareRevision: Long) : CompareView
    data class Declined(override val compareRevision: Long, val reason: String) : CompareView

    /** "Changes requires UTF-8 text. View the original bytes in Hex or Base64." */
    data class NeedsText(override val compareRevision: Long) : CompareView

    data class Ready(
        override val compareRevision: Long,
        val against: CompareAgainst,
        /** Reception time of the older side (the predecessor or the base). */
        val from: Instant,
        /** Reception time of the shown message. */
        val to: Instant,
        val formattedJson: Boolean,
        val result: DiffResult.Rows,
    ) : CompareView
}
