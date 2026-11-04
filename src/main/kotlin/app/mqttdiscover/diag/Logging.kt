package app.mqttdiscover.diag

import app.mqttdiscover.profiles.ConfigLocation
import org.jboss.logmanager.LogContext
import org.jboss.logmanager.formatters.PatternFormatter
import org.jboss.logmanager.handlers.SizeRotatingFileHandler
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level

/**
 * Rotating file log, 10 MB × 5 (§16). Callers log events with topics, sizes and outcomes only; payloads, passwords,
 * keys and property values never reach a log call.
 */
object Logging {
    private const val FILE = "mqtt-discover.log"
    private const val ROTATE_BYTES = 10L * 1024 * 1024
    private const val BACKUPS = 4
    private const val JUL_MANAGER = "java.util.logging.manager"
    private var handler: SizeRotatingFileHandler? = null

    // The LogManager root rather than the JUL root: if JUL was initialised before configureProviders, the two differ.
    private fun rootLogger() = LogContext.getLogContext().getLogger("")

    /**
     * Routes jboss-logging explicitly to JBoss LogManager instead of letting it probe the classpath. Call first in
     * `main`, before anything logs; the JUL manager property is set only when the launcher did not pass it.
     */
    fun configureProviders() {
        System.setProperty("org.jboss.logging.provider", "jboss")
        if (System.getProperty(JUL_MANAGER) == null) System.setProperty(JUL_MANAGER, "org.jboss.logmanager.LogManager")
    }

    /** Returns the log file, or null when [dir] can't be written; the app then runs without a file log. */
    @Synchronized
    fun init(dir: Path = ConfigLocation.logDirectory()): Path? {
        close()
        val file = dir.resolve(FILE)
        val h = try {
            Files.createDirectories(dir)
            if (!Files.isWritable(dir)) return null
            SizeRotatingFileHandler(file.toFile(), true).apply {
                setRotateSize(ROTATE_BYTES)
                setMaxBackupIndex(BACKUPS)
                setAutoFlush(true)
                encoding = "UTF-8"
                level = Level.INFO
                formatter = PatternFormatter("%d{yyyy-MM-dd HH:mm:ss.SSS} %-5p [%c{1}] (%t) %s%e%n")
            }
        } catch (_: Exception) {
            return null
        }
        rootLogger().addHandler(h)
        handler = h
        return file
    }

    fun warning(dir: Path = ConfigLocation.logDirectory()) = "Logging is off: $dir isn’t writable."

    @Synchronized
    fun flush() {
        handler?.flush()
    }

    @Synchronized
    fun close() {
        handler?.let {
            rootLogger().removeHandler(it)
            it.close()
        }
        handler = null
    }
}
