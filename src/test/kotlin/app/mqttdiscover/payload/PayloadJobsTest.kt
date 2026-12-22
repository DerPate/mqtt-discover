package app.mqttdiscover.payload

import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.IngressQueue
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.rec
import app.mqttdiscover.runtime.stateOwnerThread
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PayloadJobsTest {
    private val limits = RuntimeLimits()
    private val ownerThread = stateOwnerThread("state-owner-test")
    private val owner = StateOwner(limits, IngressQueue(limits), ownerThread)
    private val jobs = PayloadJobs(owner, limits)
    private val watcher = CoroutineScope(Dispatchers.Unconfined)

    @AfterTest
    fun close() {
        watcher.cancel()
        ownerThread.close()
    }

    private suspend fun ready(rev: Long): PayloadView.Ready =
        withTimeout(20_000) { jobs.view.first { it.selectionRevision == rev && it is PayloadView.Ready } } as PayloadView.Ready

    private suspend fun done(): SearchState.Done = withTimeout(20_000) { jobs.search.first { it is SearchState.Done } } as SearchState.Done

    private fun json(bytes: Int): ByteArray {
        val unit = """{"id":12345,"name":"sensor","v":[1,2,3]},""".encodeToByteArray()
        val n = bytes / unit.size
        val out = ByteArray(n * unit.size + 3)
        out[0] = '['.code.toByte()
        for (i in 0 until n * unit.size) out[i + 1] = unit[i % unit.size]
        out[out.size - 2] = '0'.code.toByte()
        out[out.size - 1] = ']'.code.toByte()
        return out
    }

    private suspend fun bytes(rev: Long): PayloadView.Bytes =
        withTimeout(20_000) { jobs.view.first { it.selectionRevision == rev && it is PayloadView.Bytes } } as PayloadView.Bytes

    @Test
    fun `binary payloads open as Hex rows and text can be shown as Base64`() = runBlocking<Unit> {
        val binary = rec("bin", payload = byteArrayOf(0, -1, 127))
        jobs.show(binary, ViewMode.RAW, 1)
        val hex = bytes(1)
        assertTrue(hex.binary)
        assertEquals(PayloadEncoding.HEX, hex.rows.encoding)
        assertEquals("00 ff 7f", hex.rows.rowText(0))
        jobs.show(binary, ViewMode.BASE64, 2)
        assertEquals("AP9/", bytes(2).rows.rowText(0))

        val text = rec("text", payload = "ab".encodeToByteArray())
        jobs.show(text, ViewMode.BASE64, 3)
        val b64 = bytes(3)
        assertEquals(false, b64.binary)
        assertEquals("YWI=", b64.rows.rowText(0))
        jobs.show(text, ViewMode.RAW, 4)
        ready(4)
    }

    @Test
    fun `a stale Hex selection is never published over a newer one`() = runBlocking<Unit> {
        // One worker thread, held busy until both selections are requested: otherwise the cheap Hex view of revision 1
        // can legitimately finish before revision 2 is requested on a slow machine (CI) and the check means nothing.
        val worker = Executors.newSingleThreadExecutor()
        try {
            val gate = CountDownLatch(1)
            worker.execute { gate.await() }
            val gated = PayloadJobs(owner, limits, worker.asCoroutineDispatcher())
            val seen = Collections.synchronizedList(ArrayList<PayloadView>())
            watcher.launch { gated.view.collect { seen += it } }
            val big = rec("big", payload = ByteArray(25_000_000) { -1 })
            gated.show(big, ViewMode.RAW, 1)
            gated.show(rec("small", payload = "x".encodeToByteArray()), ViewMode.HEX, 2)
            gate.countDown()
            val v = withTimeout(20_000) { gated.view.first { it.selectionRevision == 2L && it is PayloadView.Bytes } } as PayloadView.Bytes
            assertEquals("78", v.rows.rowText(0))
            assertTrue(seen.none { it.selectionRevision == 1L && it is PayloadView.Bytes }, seen.toString())
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun `a new pane width rewraps the text, its notice and the search, but keeps the formatted copy`() = runBlocking<Unit> {
        jobs.show(rec("j", payload = """{"a":"${"x".repeat(300)}y"}""".encodeToByteArray()), ViewMode.FORMATTED, 1)
        jobs.find("y")
        val old = ready(1)
        assertEquals(100, old.index.wrapColumns)
        val before = done()
        assertSame(old.index, before.index)
        jobs.wrap(RowWrap(203, 40))
        val v = withTimeout(20_000) { jobs.view.first { it is PayloadView.Ready && it.index !== old.index } } as PayloadView.Ready
        assertEquals(200, v.index.wrapColumns)
        assertSame(old.src, v.src)
        assertSame(old.blocks, v.blocks)
        val found = withTimeout(20_000) { jobs.search.first { it is SearchState.Done && it.index === v.index } } as SearchState.Done
        assertEquals(listOf(2), found.result.matchRows.toList())
        jobs.show(v.record, ViewMode.FORMATTED, 2)
        assertEquals(200, ready(2).index.wrapColumns)
    }

    @Test
    fun `a width that arrives while a message is prepared still applies`() = runBlocking<Unit> {
        jobs.show(rec("big", payload = json(8_000_000)), ViewMode.FORMATTED, 1)
        jobs.wrap(RowWrap(183, 40))
        jobs.wrap(RowWrap(210, 40))
        withTimeout(20_000) { jobs.view.first { it is PayloadView.Ready && it.index.wrapColumns == RowWrap(210, 40).columnsFor(it.src) } }
    }

    @Test
    fun `without storage for the blocks the formatted text is shown without folding`() = runBlocking<Unit> {
        val payload = """{"a":[1,2]}""".encodeToByteArray()
        jobs.show(rec("j", payload = payload), ViewMode.FORMATTED, 1)
        val full = ready(1)
        assertEquals(2, full.blocks!!.count)
        val small = RuntimeLimits(payloadBudgetBytes = full.src.size + full.blocks.bytes - 1)
        stateOwnerThread("state-owner-small").use { thread ->
            val tight = PayloadJobs(StateOwner(small, IngressQueue(small), thread), small)
            tight.show(rec("j", payload = payload), ViewMode.FORMATTED, 1)
            val v = withTimeout(20_000) { tight.view.first { it.selectionRevision == 1L && it is PayloadView.Ready } } as PayloadView.Ready
            assertEquals("{", v.index.rowText(v.src, 0))
            assertEquals(null, v.blocks)
            assertEquals(null, v.notice)
        }
    }

    @Test
    fun `formatting that cannot reserve its buffers keeps the complete raw view`() = runBlocking<Unit> {
        val budget = AppResourceBudget(RuntimeLimits(transientBudgetBytes = 10))
        val tight = PayloadJobs(owner, limits, budget = budget)
        tight.show(rec("j", payload = """{"a":1}""".encodeToByteArray()), ViewMode.FORMATTED, 1)
        val v = withTimeout(20_000) { tight.view.first { it.selectionRevision == 1L && it is PayloadView.Ready } } as PayloadView.Ready
        assertEquals("""{"a":1}""", v.src.copyRange(0, v.src.size).decodeToString())
        assertEquals(
            "Formatted view isn’t available: there isn’t enough memory for it right now. The raw view below is complete.",
            v.notice?.text,
        )
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }

    @Test
    fun `new selection cancels the running job and stale results are dropped`() = runBlocking<Unit> {
        val seen = Collections.synchronizedList(ArrayList<PayloadView>())
        watcher.launch { jobs.view.collect { seen += it } }
        val big = rec("big", payload = json(25_000_000))
        val small = rec("small", payload = json(4_000_000))
        for (rev in 1L..9L) jobs.show(if (rev % 2 == 0L) small else big, ViewMode.FORMATTED, rev)
        jobs.show(small, ViewMode.FORMATTED, 10)
        val v = ready(10)
        assertSame(small, v.record)
        assertTrue(
            seen.none { it is PayloadView.Ready && it.selectionRevision != 10L },
            seen.map {
                it::class.simpleName to
                    it.selectionRevision
            }.toString(),
        )
        assertEquals(9, jobs.cancelledJobs)
        val formatted = owner.withState { ledger.bytesHeldOnlyBy(Holder.FORMATTED) }
        assertEquals(v.src.size + v.blocks!!.bytes, formatted)
    }

    @Test
    fun `re-selection while the owner is busy never leaks formatted bytes`() = runBlocking<Unit> {
        val gate = java.util.concurrent.CountDownLatch(1)
        val busy = CoroutineScope(Dispatchers.IO).launch { owner.withState { gate.await() } }
        jobs.show(rec("a", payload = json(2_000)), ViewMode.FORMATTED, 1)
        kotlinx.coroutines.delay(500) // job A has formatted and now waits in its non-cancellable hold on the busy owner
        jobs.show(rec("b", payload = json(3_000)), ViewMode.FORMATTED, 2)
        kotlinx.coroutines.delay(100)
        val c = rec("c", payload = json(4_000))
        jobs.show(c, ViewMode.FORMATTED, 3)
        kotlinx.coroutines.delay(500)
        gate.countDown()
        busy.join()
        val v = ready(3)
        assertSame(c, v.record)
        kotlinx.coroutines.delay(200)
        assertIs<PayloadView.Ready>(jobs.view.value)
        assertEquals(v.src.size + v.blocks!!.bytes, owner.withState { ledger.bytesHeldOnlyBy(Holder.FORMATTED) })
    }

    @Test
    fun `changes mode shows nothing here and releases the formatted copy`() = runBlocking<Unit> {
        val r = rec("t", payload = json(2_000))
        jobs.show(r, ViewMode.FORMATTED, 1)
        ready(1)
        jobs.show(r, ViewMode.CHANGES, 2)
        withTimeout(20_000) { jobs.view.first { it.selectionRevision == 2L && it is PayloadView.None } }
        assertEquals(0L, owner.withState { ledger.bytesHeldOnlyBy(Holder.FORMATTED) })
    }

    @Test
    fun `deep but valid json explains the nesting limit instead of claiming invalid`() = runBlocking<Unit> {
        val r = rec("t", "[".repeat(10_000) + "]".repeat(10_000))
        jobs.show(r, ViewMode.FORMATTED, 1)
        val v = ready(1)
        assertSame<Any?>(r.payload, v.src)
        assertEquals(
            Notice(NoticeKind.WARN, "Formatted view isn’t available: nesting deeper than 1,000 levels. The raw view below is complete."),
            v.notice,
        )
    }

    @Test
    fun `formatted mode falls back to raw with notice when invalid`() = runBlocking<Unit> {
        val r = rec("t", "mps=1.2")
        jobs.show(r, ViewMode.FORMATTED, 1)
        val v = ready(1)
        assertSame<Any?>(r.payload, v.src)
        assertEquals(false, v.json)
        assertEquals(Notice(NoticeKind.WARN, "Not valid JSON. Showing the payload as text."), v.notice)
        assertEquals("mps=1.2", v.index.rowText(v.src, 0))
    }

    @Test
    fun `formatted mode above the budget explains and shows raw`() = runBlocking<Unit> {
        val small = RuntimeLimits(formatBudgetBytes = 1_000)
        val j = PayloadJobs(owner, small)
        val r = rec("t", payload = json(2_000))
        j.show(r, ViewMode.FORMATTED, 1)
        val v = withTimeout(10_000) { j.view.first { it is PayloadView.Ready } } as PayloadView.Ready
        assertSame<Any?>(r.payload, v.src)
        assertEquals(
            Notice(
                NoticeKind.WARN,
                "Formatted view isn’t available: 2.0 kB is above the 1.0 kB formatting budget. The raw view below is complete.",
            ),
            v.notice,
        )
    }

    @Test
    fun `formatted output is held as FORMATTED and released on next show`() = runBlocking<Unit> {
        val r = rec("t", """{"a":[1,2]}""")
        jobs.show(r, ViewMode.FORMATTED, 1)
        val v = ready(1)
        assertEquals(true, v.json)
        assertEquals("{", v.index.rowText(v.src, 0))
        assertEquals(LINES, v.gutter)
        assertEquals(v.src.size + v.blocks!!.bytes, owner.withState { ledger.bytesHeldOnlyBy(Holder.FORMATTED) })
        jobs.show(r, ViewMode.RAW, 2)
        val raw = ready(2)
        assertSame<Any?>(r.payload, raw.src)
        assertEquals(true, raw.json)
        assertEquals(0, owner.withState { ledger.usedBytes })
    }

    @Test
    fun `find runs on the current view and is cancelled by a new show`() = runBlocking<Unit> {
        val first = rec("a", payload = json(8_000_000))
        jobs.show(first, ViewMode.RAW, 1)
        ready(1)
        jobs.find("SENSOR")
        jobs.show(rec("b", "one sensor\ntwo Sensor"), ViewMode.RAW, 2)
        val second = ready(2)
        val d = done()
        assertEquals(2, d.result.total)
        assertEquals(listOf(0, 1), d.result.matchRows.toList())
        assertSame(second.index, d.index)
        jobs.find("")
        assertIs<SearchState.Idle>(jobs.search.value)
    }

    @Test
    fun `byte offset gutter for single long line`() = runBlocking<Unit> {
        val r = rec("t", payload = ByteArray(2_500_000) { 'x'.code.toByte() })
        jobs.show(r, ViewMode.RAW, 1)
        val v = ready(1)
        assertEquals(GutterMode.BYTE_OFFSETS, v.gutter)
        assertEquals(25_000, v.index.rowCount)
        assertEquals(
            Notice(
                NoticeKind.INFO,
                "2,500,000 bytes · one line, wrapped into 25,000 rows of 100 characters · rows are decoded as you scroll · gutter shows byte offset",
            ),
            v.notice,
        )
        jobs.show(rec("t", "x".repeat(250)), ViewMode.RAW, 2)
        val shortLine = ready(2)
        assertEquals(GutterMode.BYTE_OFFSETS, shortLine.gutter)
        assertEquals(null, shortLine.notice)
    }

    @Test
    fun `none, empty and not retained`() = runBlocking<Unit> {
        jobs.show(null, ViewMode.RAW, 1)
        assertIs<PayloadView.None>(withTimeout(5_000) { jobs.view.first { it.selectionRevision == 1L } })
        jobs.show(rec("t", payload = ByteArray(0)), ViewMode.FORMATTED, 2)
        assertIs<PayloadView.Empty>(withTimeout(5_000) { jobs.view.first { it.selectionRevision == 2L } })
        jobs.show(rec("t", payload = null, size = 30_000_000), ViewMode.RAW, 3)
        assertIs<PayloadView.NotRetained>(withTimeout(5_000) { jobs.view.first { it.selectionRevision == 3L } })
    }

    private companion object {
        val LINES = GutterMode.LINE_NUMBERS
    }
}
