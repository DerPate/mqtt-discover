package app.mqttdiscover.diag

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import oshi.SystemInfo

/** Resident set of this process as the OS sees it (heap, off-heap and native), not just the JVM heap. */
object ProcessMemory {
    private val systemInfo = SystemInfo()

    fun residentBytes(): Long? = systemInfo.operatingSystem.currentProcess.residentMemory.takeIf { it > 0 }
}

/**
 * The process's resident memory, read once per second for the whole application (design §3.9) on a background
 * thread. Every workspace's status and the diagnostics report show the same app total from [latest]. The read never
 * runs on a state-owner thread: on Windows one OSHI read takes 12-50 ms, and about 2 s the first time.
 */
class ProcessMemorySampler(private val read: () -> Long? = ProcessMemory::residentBytes) {
    /** The most recent reading; null until the first one completes or while the OS reports none. */
    @Volatile
    var latest: Long? = null
        private set

    fun start(scope: CoroutineScope, dispatcher: CoroutineDispatcher = Dispatchers.IO): Job = scope.launch(dispatcher) {
        while (isActive) {
            latest = read()
            delay(ONE_SECOND_MS)
        }
    }

    private companion object {
        const val ONE_SECOND_MS = 1_000L
    }
}
