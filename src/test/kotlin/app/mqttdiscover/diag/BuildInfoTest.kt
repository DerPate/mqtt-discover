package app.mqttdiscover.diag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildInfoTest {
    @Test
    fun `the app knows the version and commit it was built from`() {
        assertEquals(System.getProperty("expected.app.version"), BuildInfo.version)
        assertTrue(BuildInfo.commit == "unknown" || Regex("[0-9a-f]{40}(-dirty)?").matches(BuildInfo.commit), BuildInfo.commit)
    }

    @Test
    fun `the build records the commit date, not a build time`() {
        assertTrue(BuildInfo.commitDate == "unknown" || Regex("""\d{4}-\d{2}-\d{2}""").matches(BuildInfo.commitDate), BuildInfo.commitDate)
        assertTrue(BuildInfo.commit == "unknown" || BuildInfo.commitDate != "unknown")
    }

    @Test
    fun `the third-party license report is in the jar`() {
        assertTrue(BuildInfo::class.java.getResource("/app/mqttdiscover/third-party-licenses.json") != null)
    }

    @Test
    fun `the HiveMQ client version comes from the build, not from a manifest entry the jar lacks`() {
        assertEquals(System.getProperty("expected.hivemq.version"), BuildInfo.hivemqClientVersion)
    }

    @Test
    fun `the diagnostics report records the build`() {
        val env = DiagnosticsReport.environmentInfo()
        assertEquals(BuildInfo.version, env.appVersion)
        assertEquals(BuildInfo.hivemqClientVersion, env.hivemqClientVersion)
    }
}
