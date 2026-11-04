package app.mqttexplorer.diag

import org.jboss.logging.Logger
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Runs in a child JVM because the test JVM is started with `-Djava.util.logging.manager` already set. */
class LogManagerSelectionTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `app and library logs reach the file log without the log manager property`() {
        val java = Path(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), ChildMain::class.java.name, dir.toString())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue(), output)
        val log = dir.resolve("mqtt-explorer.log").readText()
        assertTrue("app log line" in log, log + output)
        assertTrue("library log line" in log, log + output)
        assertFalse("No SLF4J providers" in output, output)
    }

    object ChildMain {
        @JvmStatic
        fun main(args: Array<String>) {
            Logging.configureProviders()
            Logging.init(Path(args[0]))
            Logger.getLogger(ChildMain::class.java).info("app log line")
            // logging.properties keeps io.netty at WARN, so a warning is what a library line looks like in the file.
            LoggerFactory.getLogger("io.netty.test").warn("library log line")
            Logging.flush()
        }
    }
}
