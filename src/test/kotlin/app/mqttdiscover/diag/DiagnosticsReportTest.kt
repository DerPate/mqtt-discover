package app.mqttdiscover.diag

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.UiBridge
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.runtime.stateOwnerThread
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DiagnosticsReportTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val thread = stateOwnerThread("state-owner-test")
    private val dir: Path = Files.createTempDirectory("report")

    @AfterTest
    fun tearDown() {
        scope.cancel()
        thread.close()
        dir.toFile().deleteRecursively()
    }

    private fun rig(): Pair<DiagnosticsReport, UiBridge> {
        val limits = RuntimeLimits()
        val latency = LatencyRecorder()
        val ingress = IngressQueue(limits)
        val owner = StateOwner(limits, ingress, thread, latency).also { it.start(scope) }
        val bridge = UiBridge(owner, limits, latency)
        val callbacks = CallbackRateRecorder()
        val frameTimes = listOf(0L, 16_000_000L)
        val frames = FrameStallRecorder(frameTimes.iterator()::next)
        repeat(5) {
            callbacks.onDelivery()
            ingress.offer(rec("plant/line-$it/temp", "SECRET-PAYLOAD"))
        }
        frames.onFrame()
        frames.onFrame()
        runBlocking {
            while (owner.processedCount < 5) kotlinx.coroutines.delay(5)
            bridge.tickNow()
        }
        return DiagnosticsReport(latency, frames, callbacks, { bridge.revisions.value.status }) to bridge
    }

    @Test
    fun `report round-trips with every section present`() {
        val (report, _) = rig()
        report.sample()
        val file = dir.resolve("report.json")
        report.write(file)
        val doc = jacksonObjectMapper().readValue<ReportDocument>(file.toFile())
        assertEquals(report.snapshot().copy(writtenAt = doc.writtenAt), doc)
        assertTrue(doc.environment.availableProcessors > 0)
        assertTrue(doc.environment.totalMemoryBytes > 0)
        assertTrue(doc.environment.osName.isNotBlank())
        assertNotNull(doc.environment.javaVersion)
        assertEquals(LatencyStage.entries.map { it.name }.toSet(), doc.latency.keys)
        assertEquals(5, doc.latency.getValue(LatencyStage.CALLBACK_TO_PROCESSED.name).count)
        assertEquals(5, doc.counters.received)
        assertEquals(5, doc.counters.processed)
        assertEquals(2, doc.frames.frames)
        assertEquals(5, doc.callbackRate.total)
        assertNotNull(doc.memory.peakResidentBytes)
        assertEquals(1, doc.memory.samples.size)
    }

    @Test
    fun `each workspace reports its own counters next to the app totals`() {
        val busy = StatusCounters.ZERO.copy(processed = 7, ingressLoss = 2)
        val report = DiagnosticsReport(
            LatencyRecorder(),
            FrameStallRecorder(),
            CallbackRateRecorder(),
            { busy },
            memory = { 1L },
            workspaces = { mapOf("plant" to busy, "fleet" to StatusCounters.ZERO.copy(processed = 3)) },
        ).snapshot()
        assertEquals(listOf("plant" to 7L, "fleet" to 3L), report.workspaces.map { it.profileId to it.processed })
        assertEquals(2L, report.workspaces.first().ingressLoss)
        val path = dir.resolve("report.json")
        DiagnosticsReport(LatencyRecorder(), FrameStallRecorder(), CallbackRateRecorder(), { busy }, memory = { 1L }, workspaces = {
            mapOf("plant" to busy)
        }).write(path)
        assertEquals(1, jacksonObjectMapper().readValue<ReportDocument>(path.toFile()).workspaces.size)
    }

    @Test
    fun `report never contains payload text`() {
        val (report, _) = rig()
        report.sample()
        val file = dir.resolve("report.json")
        report.write(file)
        assertFalse("SECRET-PAYLOAD" in file.readText())
        assertTrue("plant/line" !in file.readText(), "topics are not diagnostics either")
    }

    @Test
    fun `peak resident bytes is the highest sample`() {
        val values = ArrayDeque(listOf(100L, 300L, 200L))
        val report = DiagnosticsReport(
            LatencyRecorder(),
            FrameStallRecorder(),
            CallbackRateRecorder(),
            { StatusCounters.ZERO },
            memory = { values.removeFirst() },
        )
        repeat(3) { report.sample() }
        val m = report.snapshot().memory
        assertEquals(300L, m.peakResidentBytes)
        assertEquals(200L, m.currentResidentBytes)
        assertEquals(listOf(100L, 300L, 200L), m.samples.map { it.residentBytes })
    }

    @OptIn(ExperimentalCoroutinesApi::class) // advanceTimeBy
    @Test
    fun `a failed write does not stop sampling or later writes`() = kotlinx.coroutines.test.runTest {
        val path = dir.resolve("report.json")
        Files.createDirectories(path.resolve("blocker"))
        val report =
            DiagnosticsReport(LatencyRecorder(), FrameStallRecorder(), CallbackRateRecorder(), { StatusCounters.ZERO }, memory = { 1L })
        report.start(this, path, kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        testScheduler.advanceTimeBy(10_500)
        assertTrue(Files.isDirectory(path), "first write must have failed")
        path.toFile().deleteRecursively()
        testScheduler.advanceTimeBy(10_000)
        assertTrue(Files.isRegularFile(path), "a later write must succeed")
        assertEquals(20, report.snapshot().memory.samples.size)
        coroutineContext.cancelChildren()
    }
}
