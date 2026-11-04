package app.mqttdiscover.diag

import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class ProcessMemoryTest {
    @Test
    @EnabledOnOs(OS.LINUX, OS.WINDOWS)
    fun `resident bytes is plausible`() {
        val r = ProcessMemory.residentBytes()!!
        assertTrue(r in 20_000_000L..8_000_000_000L, "$r")
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    fun `resident bytes match proc VmRSS on Linux`() {
        val r = ProcessMemory.residentBytes()!!
        val vmRss = Files.readAllLines(Path.of("/proc/self/status")).first { it.startsWith("VmRSS:") }
            .removePrefix("VmRSS:").trim().substringBefore(' ').toLong() * 1024
        assertTrue(abs(r - vmRss) <= vmRss / 10, "oshi=$r vmRss=$vmRss")
    }

}
