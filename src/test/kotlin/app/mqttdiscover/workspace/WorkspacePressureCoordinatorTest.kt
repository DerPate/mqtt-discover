package app.mqttdiscover.workspace

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspacePressureCoordinatorTest {
    @Test
    fun `reclaim posts to other owners in rotation and skips owners that closed`() = runTest {
        val pressure = WorkspacePressureCoordinator()
        val requester = WorkspaceId("requester")
        val seen = mutableListOf<Pair<Int, Long>>()
        pressure.register(requester, backgroundScope, coroutineContext) { error("must not reclaim from requester") }
        val owners = (1..3).map { id ->
            pressure.register(WorkspaceId("$id"), backgroundScope, coroutineContext) { seen += id to it }
        }
        pressure.requestReclaim(requester, 10)
        assertTrue(seen.isEmpty())
        runCurrent()
        repeat(2) {
            pressure.requestReclaim(requester, 10)
            runCurrent()
        }
        assertEquals(setOf(1 to 10L, 2 to 10L, 3 to 10L), seen.toSet())
        owners[0].close()
        seen.clear()
        repeat(4) {
            pressure.requestReclaim(requester, 20)
            runCurrent()
        }
        assertEquals(mapOf(2 to 2, 3 to 2), seen.groupingBy { it.first }.eachCount())
    }
}
