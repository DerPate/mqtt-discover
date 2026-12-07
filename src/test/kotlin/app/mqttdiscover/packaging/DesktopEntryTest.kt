package app.mqttdiscover.packaging

import kotlin.io.path.Path
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * GNOME matches an X11 window to its desktop entry by WM_CLASS. OpenJDK's X11 toolkit derives WM_CLASS from the main
 * class name with dots replaced by dashes; without a matching StartupWMClass the dock shows no app icon.
 */
class DesktopEntryTest {
    private val wmClass = Class.forName("app.mqttdiscover.MainKt").name.replace('.', '-')

    @Test
    fun `desktop entry of the Arch package and the AppImage names the window class`() {
        assertEquals(listOf("StartupWMClass=$wmClass"), startupWmClass("packaging/linux/mqtt-discover.desktop"))
    }

    @Test
    fun `desktop entry template of the DEB and RPM names the window class`() {
        assertEquals(listOf("StartupWMClass=$wmClass"), startupWmClass("packaging/linux/jpackage/mqtt-discover.desktop"))
    }

    private fun startupWmClass(file: String) = Path(file).readLines().filter { it.startsWith("StartupWMClass=") }
}
