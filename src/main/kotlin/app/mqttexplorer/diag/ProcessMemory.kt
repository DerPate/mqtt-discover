package app.mqttexplorer.diag

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import com.sun.jna.platform.win32.BaseTSD.SIZE_T
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT.HANDLE
import java.nio.file.Files
import java.nio.file.Path

/** Resident set of this process as the OS sees it (heap, off-heap and native), not just the JVM heap. */
object ProcessMemory {
    private val os = System.getProperty("os.name").lowercase()

    fun residentBytes(): Long? = when {
        os.startsWith("linux") -> parseVmRss(Files.readAllLines(Path.of("/proc/self/status")))
        os.startsWith("windows") -> windowsWorkingSet()
        else -> null
    }

    internal fun parseVmRss(lines: List<String>): Long? = lines.firstOrNull { it.startsWith("VmRSS:") }
        ?.removePrefix("VmRSS:")?.trim()?.substringBefore(' ')?.toLongOrNull()?.times(1024)

    private fun windowsWorkingSet(): Long? {
        val counters = ProcessMemoryCounters()
        val ok = PsapiMemory.INSTANCE.GetProcessMemoryInfo(Kernel32.INSTANCE.GetCurrentProcess(), counters, counters.size())
        return if (ok) counters.WorkingSetSize.toLong() else null
    }
}

// jna-platform's Psapi binding has no GetProcessMemoryInfo, so the call and its struct are mapped here.
@Suppress("FunctionName")
private interface PsapiMemory : Library {
    fun GetProcessMemoryInfo(process: HANDLE, counters: ProcessMemoryCounters, cb: Int): Boolean

    companion object {
        val INSTANCE: PsapiMemory by lazy { Native.load("psapi", PsapiMemory::class.java) }
    }
}

@Structure.FieldOrder(
    "cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage",
    "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage",
)
@Suppress("PropertyName")
internal class ProcessMemoryCounters : Structure() {
    @JvmField var cb: Int = size()
    @JvmField var PageFaultCount: Int = 0
    @JvmField var PeakWorkingSetSize = SIZE_T()
    @JvmField var WorkingSetSize = SIZE_T()
    @JvmField var QuotaPeakPagedPoolUsage = SIZE_T()
    @JvmField var QuotaPagedPoolUsage = SIZE_T()
    @JvmField var QuotaPeakNonPagedPoolUsage = SIZE_T()
    @JvmField var QuotaNonPagedPoolUsage = SIZE_T()
    @JvmField var PagefileUsage = SIZE_T()
    @JvmField var PeakPagefileUsage = SIZE_T()
}
