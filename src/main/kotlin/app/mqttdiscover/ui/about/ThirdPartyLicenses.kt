package app.mqttdiscover.ui.about

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue

data class LicenseEntry(val name: String, val version: String, val license: String)

/** The runtime dependencies' licenses as the `licensee` report of the build recorded them, plus the bundled fonts (D19). */
object ThirdPartyLicenses {
    private val FONTS = listOf(LicenseEntry("Font: Inter", "", "OFL-1.1"), LicenseEntry("Font: JetBrains Mono", "", "OFL-1.1"))

    private val MAPPER = jacksonObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)

    private data class License(val identifier: String? = null, val name: String? = null, val url: String? = null)
    private data class Artifact(
        val groupId: String,
        val artifactId: String,
        val version: String,
        val spdxLicenses: List<License> = emptyList(),
        val unknownLicenses: List<License> = emptyList(),
    )

    fun parse(json: String): List<LicenseEntry> = MAPPER.readValue<List<Artifact>>(json)
        .map { a ->
            val license = a.spdxLicenses.mapNotNull { it.identifier }.ifEmpty { a.unknownLicenses.mapNotNull { it.name ?: it.url } }
            LicenseEntry("${a.groupId}:${a.artifactId}", a.version, license.joinToString(", ").ifEmpty { "Unknown" })
        }
        .sortedBy { it.name }

    fun load(): List<LicenseEntry> {
        val json = ThirdPartyLicenses::class.java.getResourceAsStream("/app/mqttdiscover/third-party-licenses.json")!!.use {
            it.readBytes().decodeToString()
        }
        return parse(json) + FONTS
    }
}

fun List<LicenseEntry>.matching(query: String): List<LicenseEntry> {
    val q = query.trim()
    return if (q.isEmpty()) this else filter { it.name.contains(q, ignoreCase = true) || it.license.contains(q, ignoreCase = true) }
}
