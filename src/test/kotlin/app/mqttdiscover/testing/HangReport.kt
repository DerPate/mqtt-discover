package app.mqttdiscover.testing

import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.TestExecutionExceptionHandler
import java.util.concurrent.TimeoutException

/**
 * When a test runs into its @Timeout, fails with the stacks of the AWT event threads (where Compose UI tests compose,
 * lay out and draw) and the heap use in the message, which Gradle prints in full: a CI log shows nothing else.
 */
class HangReport : TestExecutionExceptionHandler {
    override fun handleTestExecutionException(context: ExtensionContext, throwable: Throwable) {
        if (throwable !is TimeoutException) throw throwable
        val runtime = Runtime.getRuntime()
        val mib = 1024 * 1024
        val report = buildString {
            append("Heap: ${(runtime.totalMemory() - runtime.freeMemory()) / mib} MiB used of ")
            append("${runtime.totalMemory() / mib} MiB, max ${runtime.maxMemory() / mib} MiB\n")
            Thread.getAllStackTraces().filterKeys { it.name.startsWith("AWT-EventQueue") }.forEach { (thread, stack) ->
                append("\"${thread.name}\" ${thread.state}\n")
                stack.forEach { append("    at $it\n") }
            }
        }
        throw AssertionError(report, throwable)
    }
}
