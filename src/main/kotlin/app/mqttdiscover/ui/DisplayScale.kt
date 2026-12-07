package app.mqttdiscover.ui

import org.jboss.logging.Logger
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * HiDPI scale for X11/XWayland (D38). GNOME's XWayland native scaling gives X clients physical pixels and announces the
 * scale only through `Xft.dpi`; OpenJDK's X11 toolkit reads just `GDK_SCALE` and GSettings, so the UI came out at 1x
 * and was then shrunk by the compositor. Must run before the first AWT call: the JDK reads `sun.java2d.uiScale` once.
 */
object DisplayScale {
    private val LOG = Logger.getLogger(DisplayScale::class.java)
    private val XFT_DPI = Regex("""^Xft\.dpi:\s*(\d+)""", RegexOption.MULTILINE)
    private const val BASE_DPI = 96
    private const val XRDB_TIMEOUT_SECONDS = 2L

    fun apply() {
        val scale = uiScale(System.getProperty("os.name").orEmpty(), System.getenv(), System.getProperty(PROPERTY), ::queryXrdb)
        if (scale != null) {
            System.setProperty(PROPERTY, scale)
            LOG.infof("UI scale %s from Xft.dpi", scale)
        }
    }

    internal fun uiScale(osName: String, env: Map<String, String>, uiScaleProperty: String?, xrdb: () -> String?): String? {
        if (!osName.startsWith("Linux") || env.containsKey("GDK_SCALE") || uiScaleProperty != null) return null
        val dpi = xrdb()?.let { XFT_DPI.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: return null
        // X11 uses whole scale factors only; it would truncate a fractional uiScale the same way.
        val scale = dpi / BASE_DPI
        return if (scale >= 2) scale.toString() else null
    }

    private fun queryXrdb(): String? = try {
        val process = ProcessBuilder("xrdb", "-query").redirectErrorStream(true).start()
        if (process.waitFor(XRDB_TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) {
            process.inputStream.bufferedReader().readText()
        } else {
            process.destroy()
            null
        }
    } catch (e: IOException) {
        LOG.debugf("xrdb not available: %s", e.message)
        null
    }

    private const val PROPERTY = "sun.java2d.uiScale"
}
