package app.mqttdiscover.ui.about

import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AboutInfoTest {
    private val info = AboutInfo(
        version = "1.2.0-rc.1",
        commit = "44ebf58a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e-dirty",
        commitDate = "2026-11-05",
        java = "25.0.1 · Eclipse Adoptium",
        os = "Linux 7.2.14 · amd64",
        hivemqClient = "1.4.1",
        configDirectory = Path("/home/u/.config/mqtt-discover"),
        logDirectory = Path("/home/u/.local/state/mqtt-discover"),
    )

    @Test
    fun `the dialog shows a short commit and keeps the dirty marker`() {
        assertEquals("44ebf58-dirty", info.shortCommit)
        assertEquals("unknown", info.copy(commit = "unknown").shortCommit)
    }

    @Test
    fun `copied text has build, runtime and folders with the full commit`() {
        val text = info.asText()
        assertEquals(
            """
            MQTT Discover 1.2.0-rc.1
            Commit 44ebf58a0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e-dirty (2026-11-05)
            Java 25.0.1 · Eclipse Adoptium
            OS Linux 7.2.14 · amd64
            HiveMQ MQTT Client 1.4.1
            Configuration /home/u/.config/mqtt-discover
            Logs /home/u/.local/state/mqtt-discover
            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `the running app reports its own build and runtime`() {
        val current = AboutInfo.current(Path("/c"), Path("/l"))
        assertEquals(System.getProperty("expected.app.version"), current.version)
        assertTrue(current.java.startsWith(System.getProperty("java.version")))
        assertTrue(current.os.endsWith(System.getProperty("os.arch")))
        assertFalse(current.asText().contains("password", ignoreCase = true))
    }
}
