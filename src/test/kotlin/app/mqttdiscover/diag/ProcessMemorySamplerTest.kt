package app.mqttdiscover.diag

import kotlin.test.Test
import kotlin.test.assertEquals

class ProcessMemorySamplerTest {
    @Test
    fun `all workspaces share one sample per second`() {
        var now = 0L
        var reads = 0
        val sampler = ProcessMemorySampler(clock = { now }) { (++reads * 1_000L) }
        assertEquals(1_000L, sampler.sample())
        now = 999_000_000
        assertEquals(1_000L, sampler.sample(), "a second workspace in the same second reuses the sample")
        now = 1_000_000_000
        assertEquals(2_000L, sampler.sample())
        assertEquals(2, reads)
    }
}
