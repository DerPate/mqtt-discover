package app.mqttdiscover.ui.export

import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.export.ExportJob
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportProgress
import app.mqttdiscover.export.ExportRequest
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.runtime.PayloadLedger
import app.mqttdiscover.runtime.TopicIndex
import app.mqttdiscover.runtime.rec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ExportControllerTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-28T10:44:00Z"), ZoneOffset.UTC)

    private class FakeJob : ExportJob {
        val flow = MutableStateFlow<ExportProgress>(ExportProgress.Running(0, 0))
        override val progress: StateFlow<ExportProgress> = flow
        var cancelled = false
        override fun cancel() {
            cancelled = true
        }
    }

    private class Rig(val chosen: Path?) {
        val requests = mutableListOf<ExportRequest>()
        val suggested = mutableListOf<String>()
        val job = FakeJob()
    }

    private fun kotlinx.coroutines.test.TestScope.controller(rig: Rig) = ExportController(
        startExport = { r ->
            rig.requests += r
            rig.job
        },
        scope = backgroundScope,
        count = { 3 },
        chooseFile = { name ->
            rig.suggested += name
            rig.chosen
        },
        clock = clock,
    )

    @Test
    fun `open shows the dialog with the record count`() = runTest {
        val c = controller(Rig(null))
        c.open(ExportScope.Topic("plant/a"))
        runCurrent()
        assertEquals(ExportUiState.Dialog(ExportScope.Topic("plant/a"), 3), c.state.value)
    }

    @Test
    fun `a chosen file starts the job with the suggested name`() = runTest {
        val rig = Rig(Path.of("out", "x.jsonl"))
        val c = controller(rig)
        c.open(ExportScope.Subtree("plant/line-2"))
        runCurrent()
        c.start(ExportMode.SCRIPTS, null, null)
        runCurrent()
        assertEquals(listOf("plant_line-2-2026-11-28T10-44Z.jsonl"), rig.suggested)
        val r = rig.requests.single()
        assertEquals(ExportScope.Subtree("plant/line-2"), r.scope)
        assertEquals(Path.of("out", "x.jsonl"), r.destination)
        assertEquals(ExportUiState.Running("plant/line-2", 0, 0), c.state.value)
        rig.job.flow.value = ExportProgress.Running(2, 3)
        runCurrent()
        assertEquals(ExportUiState.Running("plant/line-2", 2, 3), c.state.value)
    }

    @Test
    fun `a cancelled save dialog starts nothing and keeps the dialog`() = runTest {
        val rig = Rig(null)
        val c = controller(rig)
        c.open(ExportScope.Topic("t"))
        runCurrent()
        c.start(ExportMode.SCRIPTS, null, null)
        runCurrent()
        assertTrue(rig.requests.isEmpty())
        assertIs<ExportUiState.Dialog>(c.state.value)
    }

    @Test
    fun `Cancel cancels the job`() = runTest {
        val rig = Rig(Path.of("x.jsonl"))
        val c = controller(rig)
        c.open(ExportScope.Topic("t"))
        runCurrent()
        c.start(ExportMode.SCRIPTS, null, null)
        runCurrent()
        c.cancel()
        assertTrue(rig.job.cancelled)
    }

    @Test
    fun `outcomes map to the agreed copy`() = runTest {
        val dest = Path.of("dir", "out.jsonl")
        val rig = Rig(dest)
        val c = controller(rig)
        c.open(ExportScope.Topic("t"))
        runCurrent()
        c.start(ExportMode.SCRIPTS, null, null)
        runCurrent()
        rig.job.flow.value = ExportProgress.Done(dest, 1_204, 2)
        runCurrent()
        assertEquals(
            ExportUiState.Finished(
                "Exported 1,204 records to out.jsonl. 2 payloads were no longer available and are marked payloadRetained=false.",
                warn = true,
                file = dest,
            ),
            c.state.value,
        )
        assertEquals("Exported 3 records to out.jsonl.", ExportController.text(ExportProgress.Done(dest, 3, 0)))
        assertEquals(
            "Export failed: No space left on device. Nothing was written to out.jsonl.",
            ExportController.text(ExportProgress.Failed(dest, "No space left on device")),
        )
        assertEquals("Export cancelled. Nothing was written to out.jsonl.", ExportController.text(ExportProgress.Cancelled(dest)))
        assertEquals("Nothing to export: t has no messages in history.", ExportController.text(ExportProgress.NothingToExport("t")))
        c.dismiss()
        assertEquals(ExportUiState.Idle, c.state.value)
    }

    @Test
    fun `sharing mode suggests the profile name first`() = runTest {
        val rig = Rig(null)
        val c = controller(rig)
        c.open(ExportScope.Topic("t"))
        runCurrent()
        c.start(
            ExportMode.SHARING,
            app.mqttdiscover.export.ExportSource(
                "staging",
                "h",
                1,
                app.mqttdiscover.profiles.Transport.Tcp,
                app.mqttdiscover.profiles.SecurityMode.NONE,
                app.mqttdiscover.core.MqttVersion.V5,
                emptyList(),
            ),
            null,
        )
        runCurrent()
        assertEquals("staging-t-2026-11-28T10-44Z.jsonl", rig.suggested.single())
    }

    @Test
    fun `a leaf exports its messages and a node with children its subtree`() {
        val limits = RuntimeLimits()
        val index = TopicIndex(limits, PayloadLedger(limits.payloadBudgetBytes))
        index.apply(rec("plant/a", "1"))
        index.apply(rec("plant/b/c", "2"))
        index.apply(rec("plant/b", "3"))
        assertEquals(ExportScope.Topic("plant/a"), exportScopeOf(index, setOf("plant/a")))
        assertEquals(ExportScope.Subtree("plant/b"), exportScopeOf(index, setOf("plant/b")))
        assertEquals(ExportScope.Subtree("plant"), exportScopeOf(index, setOf("plant")))
        assertNull(exportScopeOf(index, setOf("plant/a", "plant/b")))
        assertNull(exportScopeOf(index, setOf("nope")))
    }
}
