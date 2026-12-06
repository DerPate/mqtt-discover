package app.mqttdiscover.diag

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ProcessMemorySamplerTest {
    @Test
    fun `reads once per second for the whole app and keeps the latest value`() = runTest {
        var reads = 0
        val sampler = ProcessMemorySampler { ++reads * 1_000L }
        assertNull(sampler.latest)
        sampler.start(backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()
        assertEquals(1_000L, sampler.latest)
        advanceTimeBy(999)
        runCurrent()
        assertEquals(1, reads, "any number of readers within the second share the one reading")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2_000L, sampler.latest)
        assertEquals(2, reads)
    }
}
