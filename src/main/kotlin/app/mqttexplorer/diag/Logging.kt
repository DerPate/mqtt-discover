package app.mqttexplorer.diag

import app.mqttexplorer.profiles.ConfigLocation
import org.jboss.logmanager.formatters.PatternFormatter
import org.jboss.logmanager.handlers.SizeRotatingFileHandler
import java.nio.file.Files
import java.nio.file.Path
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Rotating file log, 10 MB × 5 (§16). Callers log events with topics, sizes and outcomes only; payloads, passwords,
 * keys and property values never reach a log call.
 */
object Logging {
    private const val FILE = "mqtt-explorer.log"
    private const val ROTATE_BYTES = 10L * 1024 * 1024
    private const val BACKUPS = 4
    private var handler: SizeRotatingFileHandler? = null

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
        Logger.getLogger("").addHandler(h)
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
            Logger.getLogger("").removeHandler(it)
            it.close()
        }
        handler = null
    }
}
