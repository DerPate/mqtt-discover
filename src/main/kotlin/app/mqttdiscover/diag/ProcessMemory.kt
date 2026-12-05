package app.mqttdiscover.diag

import oshi.SystemInfo

/** Resident set of this process as the OS sees it (heap, off-heap and native), not just the JVM heap. */
object ProcessMemory {
    private val systemInfo = SystemInfo()

    fun residentBytes(): Long? = systemInfo.operatingSystem.currentProcess.residentMemory.takeIf { it > 0 }
}

/**
 * The process's resident memory, read at most once per second for the whole application (design §3.9): every
 * workspace's status shows the same app total instead of sampling the process once each.
 */
class ProcessMemorySampler(
    private val clock: () -> Long = System::nanoTime,
    private val read: () -> Long? = ProcessMemory::residentBytes,
) {
    private var sampledAt: Long? = null
    private var value: Long? = null

    @Synchronized
    fun sample(): Long? {
        val now = clock()
        val at = sampledAt
        if (at == null || now - at >= ONE_SECOND_NANOS) {
            value = read()
            sampledAt = now
        }
        return value
    }

    private companion object {
        const val ONE_SECOND_NANOS = 1_000_000_000L
    }
}
