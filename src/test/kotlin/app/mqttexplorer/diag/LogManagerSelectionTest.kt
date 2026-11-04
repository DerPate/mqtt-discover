package app.mqttexplorer.diag

import org.jboss.logging.Logger
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogManagerSelectionTest {
    @TempDir
    lateinit var dir: Path

    // Guards the provider choice: jboss-logging falls back to JUL (where the file handler sits) as long as no slf4j binding is on the classpath.
    @Test
    fun `the file log works when the JVM was started without a log manager property`() {
        val java = Path(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), ChildMain::class.java.name, dir.toString())
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue(), output)
        assertTrue("child log line" in dir.resolve("mqtt-explorer.log").readText(), output)
    }

    object ChildMain {
        @JvmStatic
        fun main(args: Array<String>) {
            Logging.init(Path(args[0]))
            Logger.getLogger(ChildMain::class.java).info("child log line")
            Logging.flush()
        }
    }
}
