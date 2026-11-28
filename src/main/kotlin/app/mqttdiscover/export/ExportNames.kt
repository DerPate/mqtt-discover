package app.mqttdiscover.export

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Default file names for the save dialog (design §6.2, §6.3), safe on Linux and Windows. */
object ExportNames {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm'Z'").withZone(ZoneOffset.UTC)
    private val unsafe = Regex("[/\\\\<>:\"|?*\\p{Cntrl}]")

    fun defaultFileName(scope: ExportScope, mode: ExportMode, profileName: String?, now: Instant): String {
        val prefix = if (mode == ExportMode.SHARING && !profileName.isNullOrEmpty()) sanitize(profileName) + "-" else ""
        return "$prefix${sanitize(scope.path)}-${stamp.format(now)}.jsonl"
    }

    private fun sanitize(s: String) = s.replace(unsafe, "_")
}
