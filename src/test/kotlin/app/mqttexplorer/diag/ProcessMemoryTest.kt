package app.mqttexplorer.diag

import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProcessMemoryTest {
    @Test
    @EnabledOnOs(OS.LINUX, OS.WINDOWS)
    fun `resident bytes is plausible`() {
        val r = ProcessMemory.residentBytes()!!
        assertTrue(r in 20_000_000L..8_000_000_000L, "$r")
    }

    @Test
    fun `parses VmRSS in kB`() {
        assertEquals(662_600L * 1024, ProcessMemory.parseVmRss(listOf("Name:\tjava", "VmRSS:\t  662600 kB", "VmSwap:\t0 kB")))
        assertEquals(null, ProcessMemory.parseVmRss(listOf("Name:\tjava")))
    }
}
