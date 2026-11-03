package app.mqttexplorer.diag

import oshi.SystemInfo

/** Resident set of this process as the OS sees it (heap, off-heap and native), not just the JVM heap. */
object ProcessMemory {
    private val systemInfo = SystemInfo()

    fun residentBytes(): Long? = systemInfo.operatingSystem.currentProcess.residentMemory.takeIf { it > 0 }
}
