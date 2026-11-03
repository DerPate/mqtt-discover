package app.mqttexplorer.profiles

import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigLocationTest {
    @Test
    fun `config location per OS`() {
        assertEquals(Path("/x/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Linux", mapOf("XDG_CONFIG_HOME" to "/x"), Path("/h")))
        assertEquals(Path("/h/.config/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Linux", emptyMap(), Path("/h")))
        assertEquals(Path("C:/A/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Windows 11", mapOf("APPDATA" to "C:/A"), Path("/h")))
    }
}
