package app.mqttdiscover.compare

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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CompareJobsTest {
    private val limits = RuntimeLimits()
    private val ownerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownerThread = stateOwnerThread("state-owner-test")
    private val owner = StateOwner(limits, IngressQueue(limits), ownerThread).also { it.start(ownerScope) }
    private val jobs = CompareJobs(owner, limits)

    @AfterTest
    fun close() {
        ownerScope.cancel()
        ownerThread.close()
    }

    private suspend fun settled(rev: Long): CompareView =
        withTimeout(20_000) { jobs.view.first { it.compareRevision == rev && it !is CompareView.Loading && it !is CompareView.None } }

    private suspend fun compareHolds() = owner.withState { ledger.countHeldBy(Holder.COMPARE) }

    private fun json(bytes: Int): String {
        val unit = """{"id":12345,"name":"sensor","v":[1,2,3]},"""
        return "[" + unit.repeat(bytes / unit.length) + "0]"
    }

    @Test
    fun `diff against previous formats JSON first`() = runBlocking<Unit> {
        val older = rec("t", """{"state":"running","t":70}""")
        val newer = rec("t", """{"state":"stopped","t":70}""")
        jobs.show(newer, older, CompareAgainst.PREVIOUS, 1)
        val v = assertIs<CompareView.Ready>(settled(1))
        assertTrue(v.formattedJson)
        assertEquals(CompareAgainst.PREVIOUS, v.against)
        assertEquals(older.receivedAt, v.from)
        assertEquals(newer.receivedAt, v.to)
        assertEquals(listOf("  \"state\": \"running\","), v.result.rows.filter { it.kind == DiffKind.REMOVED }.map { it.text })
        assertEquals(listOf("  \"state\": \"stopped\","), v.result.rows.filter { it.kind == DiffKind.ADDED }.map { it.text })
    }

    @Test
    fun `binary input needs a byte view instead of a text comparison`() = runBlocking<Unit> {
        jobs.show(rec("t", payload = byteArrayOf(0, -1)), rec("t", "on"), CompareAgainst.PREVIOUS, 1)
        assertIs<CompareView.NeedsText>(settled(1))
        jobs.show(rec("t", "on"), rec("t", payload = byteArrayOf(-61)), CompareAgainst.PREVIOUS, 2)
        assertIs<CompareView.NeedsText>(settled(2))
        assertEquals(0, compareHolds())
    }

    @Test
    fun `a diff that cannot reserve its buffers is declined and holds nothing`() = runBlocking<Unit> {
        val budget = AppResourceBudget(RuntimeLimits(transientBudgetBytes = 4))
        val tight = CompareJobs(owner, limits, budget = budget)
        tight.show(rec("t", "on"), rec("t", "off"), CompareAgainst.PREVIOUS, 1)
        val v =
            withTimeout(20_000) { tight.view.first { it.compareRevision == 1L && it !is CompareView.Loading && it !is CompareView.None } }
        assertEquals(CompareView.Declined(1, "there isn’t enough memory for it right now"), v)
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
        assertEquals(0, compareHolds())
    }

    @Test
    fun `plain text is compared raw`() = runBlocking<Unit> {
        jobs.show(rec("t", "on"), rec("t", "off"), CompareAgainst.PREVIOUS, 1)
        val v = assertIs<CompareView.Ready>(settled(1))
        assertEquals(false, v.formattedJson)
        assertEquals(1, v.result.changedLines)
    }

    @Test
    fun `missing predecessor and same-as-base states`() = runBlocking<Unit> {
        val r = rec("t", "1")
        jobs.show(r, null, CompareAgainst.PREVIOUS, 1)
        assertIs<CompareView.NoPredecessor>(settled(1))
        jobs.show(r, r, CompareAgainst.BASE, 2)
        assertIs<CompareView.SameAsBase>(settled(2))
    }

    @Test
    fun `evicted base still compares and stop releases every hold`() = runBlocking<Unit> {
        // The base is not in history at all, as after eviction; only the job's own holds keep it accounted.
        val base = rec("t", "a\nb\nc")
        val shown = rec("t", "a\nB\nc")
        jobs.show(shown, base, CompareAgainst.BASE, 1)
        assertIs<CompareView.Ready>(settled(1))
        assertTrue(compareHolds() > 0)
        jobs.stop()
        // stop() releases the holds before it publishes None, so wait for None; polling the holds raced the publish.
        withTimeout(5_000) { jobs.view.first { it is CompareView.None } }
        assertEquals(0, compareHolds())
    }

    @Test
    fun `rapid shows publish only the last result and leave no holds`() = runBlocking<Unit> {
        val a = rec("t", json(2_000_000))
        val b = rec("t", json(2_000_000).replaceFirst("12345", "54321"))
        for (rev in 1L..20L) jobs.show(if (rev % 2 == 0L) a else b, if (rev % 2 == 0L) b else a, CompareAgainst.PREVIOUS, rev)
        val v = settled(20)
        assertEquals(20, v.compareRevision)
        delay(200)
        assertEquals(20, jobs.view.value.compareRevision)
        jobs.stop()
        withTimeout(5_000) { while (compareHolds() != 0) delay(10) }
    }

    @Test
    fun `a request cancelled before it starts still waits for the running job and leaves no holds`() = runBlocking<Unit> {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val compare = CompareJobs(owner, limits, dispatcher = executor.asCoroutineDispatcher())
        fun blockOwner(): java.util.concurrent.CountDownLatch {
            val gate = java.util.concurrent.CountDownLatch(1)
            CoroutineScope(Dispatchers.IO).launch { owner.withState { gate.await() } }
            return gate
        }
        fun blockCompare(): java.util.concurrent.CountDownLatch {
            val gate = java.util.concurrent.CountDownLatch(1)
            executor.submit { gate.await() }
            return gate
        }
        try {
            // Job A gets past its start and then waits on a busy owner to retain its records.
            val owner1 = blockOwner()
            delay(100)
            compare.show(rec("t", """{"a":1}"""), rec("t", """{"a":2}"""), CompareAgainst.PREVIOUS, 1)
            delay(100)
            val worker1 = blockCompare()
            owner1.countDown()
            delay(100)
            val owner2 = blockOwner()
            delay(100)
            worker1.countDown()
            delay(100)
            // B is cancelled by stop() before it is ever dispatched.
            val worker2 = blockCompare()
            compare.show(rec("t", """{"b":1}"""), rec("t", """{"b":2}"""), CompareAgainst.PREVIOUS, 2)
            compare.stop()
            worker2.countDown()
            delay(100)
            owner2.countDown()
            delay(1_000)
            assertEquals(0, compareHolds())
            assertIs<CompareView.None>(compare.view.value)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `not-kept payload is declined with the reason`() = runBlocking<Unit> {
        jobs.show(rec("t", text = null, size = 30_000_000), rec("t", "x"), CompareAgainst.PREVIOUS, 1)
        assertEquals(CompareView.Declined(1, "the payload was not kept (over the size or memory limit)"), settled(1))
    }

    @Test
    fun `JSON over the format budget falls back to raw and is declined for line length`() = runBlocking<Unit> {
        val small = CompareJobs(owner, RuntimeLimits(formatBudgetBytes = 1_000))
        small.show(rec("t", json(20_000)), rec("t", json(20_000)), CompareAgainst.PREVIOUS, 1)
        val v = withTimeout(20_000) { small.view.first { it is CompareView.Declined } }
        assertEquals(CompareView.Declined(1, "a single line is longer than 10,000 characters"), v)
    }
}
