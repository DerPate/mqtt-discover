package app.mqttdiscover.ui.about

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThirdPartyLicensesTest {
    private val report = """
        [
          {"groupId":"org.b","artifactId":"spdx","version":"1.0",
           "spdxLicenses":[{"identifier":"Apache-2.0","name":"Apache License 2.0","url":"u"},{"identifier":"MIT","name":"MIT License","url":"u"}]},
          {"groupId":"org.a","artifactId":"named","version":"2.0",
           "unknownLicenses":[{"name":"Bouncy Castle Licence","url":"https://www.bouncycastle.org/licence.html"}]},
          {"groupId":"org.c","artifactId":"bare","version":"3.0"},
          {"groupId":"org.d","artifactId":"url-only","version":"4.0","unknownLicenses":[{"url":"https://example.org/license"}]}
        ]
    """.trimIndent()

    @Test
    fun `SPDX identifiers first, else the published license name, else Unknown`() {
        assertEquals(
            listOf(
                LicenseEntry("org.a:named", "2.0", "Bouncy Castle Licence"),
                LicenseEntry("org.b:spdx", "1.0", "Apache-2.0, MIT"),
                LicenseEntry("org.c:bare", "3.0", "Unknown"),
                LicenseEntry("org.d:url-only", "4.0", "https://example.org/license"),
            ),
            ThirdPartyLicenses.parse(report),
        )
    }

    @Test
    fun `the full list holds the runtime dependencies from the build and the bundled fonts`() {
        val all = ThirdPartyLicenses.load()
        assertTrue(all.any { it.name == "com.hivemq:hivemq-mqtt-client" && it.license == "Apache-2.0" }, all.toString())
        assertTrue(all.none { it.name.startsWith("org.junit") || it.name.startsWith("org.testcontainers") })
        assertEquals(listOf("Font: Inter", "Font: JetBrains Mono"), all.takeLast(2).map { it.name })
    }

    @Test
    fun `filter matches name or license, ignoring case`() {
        val entries = ThirdPartyLicenses.parse(report)
        assertEquals(listOf("org.a:named"), entries.matching("bouncy").map { it.name })
        assertEquals(listOf("org.b:spdx"), entries.matching("MIT").map { it.name })
        assertEquals(entries, entries.matching(" "))
    }
}
