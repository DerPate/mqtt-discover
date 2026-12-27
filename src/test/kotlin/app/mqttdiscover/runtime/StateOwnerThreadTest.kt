package app.mqttdiscover.runtime

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StateOwnerThreadTest {
    @Test
    fun `runs everything on one named daemon thread`() = runBlocking<Unit> {
        stateOwnerThread("state-owner-test").use { ctx ->
            val threads = List(20) { async(ctx) { Thread.currentThread() } }.awaitAll().toSet()
            val thread = threads.single()
            // Read on the thread itself from a plain task: in coroutine debug mode (on with -ea in tests) a coroutine
            // renames its thread to "<name> @coroutine#N" while it runs, so reading `thread.name` from here races it.
            val name = ctx.executor.submitTask { Thread.currentThread().name }
            assertEquals("state-owner-test", name)
            assertTrue(thread === ctx.executor.submitTask { Thread.currentThread() })
            // A daemon thread, like newSingleThreadContext's, so an open workspace never keeps the JVM alive.
            assertTrue(thread.isDaemon)
            // Scheduled, like newSingleThreadContext, so `delay` is timed on this thread rather than via DefaultExecutor.
            assertTrue(ctx.executor is ScheduledExecutorService)
        }
    }

    @Test
    fun `close shuts the thread down`() {
        val ctx = stateOwnerThread("state-owner-closed")
        ctx.close()
        assertFailsWith<RejectedExecutionException> { ctx.executor.execute {} }
    }
}

private fun <T> Executor.submitTask(task: () -> T): T = (this as ExecutorService).submit(Callable { task() }).get()
