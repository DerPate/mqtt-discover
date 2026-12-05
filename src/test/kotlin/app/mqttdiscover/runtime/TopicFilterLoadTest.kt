package app.mqttdiscover.runtime

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.diag.LatencyRecorder
import com.sun.management.ThreadMXBean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@EnabledIfEnvironmentVariable(named = "MQTTDISCOVER_TOPIC_PROBE", matches = "1")
class TopicFilterLoadTest {
    @Test
    fun `measure search handoff at the topology limit during traffic`(): Unit = runBlocking {
        val limits = RuntimeLimits()
        val queue = IngressQueue(limits)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val memory = ManagementFactory.getPlatformMXBean(ThreadMXBean::class.java)
        newSingleThreadContext("topic-search-measurement").use { thread ->
            val owner = StateOwner(limits, queue, thread)
            val bridge = UiBridge(owner, limits, LatencyRecorder(), memory = { null })
            try {
                owner.start(scope)
                repeat(limits.topologyMaxTopics) { queue.offer(rec("sensor-$it")) }
                withTimeout(60.seconds) { while (owner.processedCount < limits.topologyMaxTopics) delay(5) }
                val updates = scope.launch {
                    while (isActive) {
                        repeat(20) { queue.offer(rec("sensor-$it")) }
                        delay(10)
                    }
                }
                withTimeout(5.seconds) { while (owner.processedCount <= limits.topologyMaxTopics) delay(5) }
                for ((query, matches) in listOf("99999" to 1, "sensor-" to 100_000, "sensor-" to 100_000)) {
                    val start = System.nanoTime()
                    owner.setTopicQuery(query)
                    val bytes = withContext(thread) {
                        val before = memory.currentThreadAllocatedBytes
                        bridge.tickNow()
                        memory.currentThreadAllocatedBytes - before
                    }
                    val millis = (System.nanoTime() - start) / 1_000_000
                    assertEquals(matches, bridge.revisions.value.matchCount)
                    assertEquals(limits.topologyMaxTopics, bridge.revisions.value.totalTopics)
                    println("query=$query matches=$matches handoffMs=$millis ownerAllocatedBytes=$bytes")
                    assertTrue(millis < 1000, "search handoff took $millis ms")
                }
                updates.cancel()
            } finally {
                scope.cancel()
            }
        }
    }
}
