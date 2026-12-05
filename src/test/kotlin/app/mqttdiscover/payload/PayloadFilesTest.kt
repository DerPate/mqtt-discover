package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteArraySource
import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.RuntimeLimits
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PayloadFilesTest {
    @TempDir
    lateinit var dir: Path

    private val max = 26_214_400
    private val budget = AppResourceBudget(RuntimeLimits())
    private val files = PayloadFiles(budget)

    private fun every(n: Int) = ByteArray(n) { it.toByte() }

    @Test
    fun `raw bytes round-trip exactly, including an empty file`() = runBlocking<Unit> {
        for (n in listOf(0, 1, 256, 70_000)) {
            val original = every(n)
            val out = dir.resolve("out-$n.bin")
            files.saveRaw(out, ByteArraySource(original))
            assertContentEquals(original, out.readBytes())
            assertContentEquals(original, files.loadRaw(out, max).copyBytes())
        }
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }

    @Test
    fun `the message limit is accepted and one byte more is refused`() = runBlocking<Unit> {
        val exact = dir.resolve("exact.bin").also { it.writeBytes(ByteArray(max)) }
        assertEquals(max, files.loadRaw(exact, max).size)
        val over = dir.resolve("over.bin").also { it.writeBytes(ByteArray(max + 1)) }
        assertFailsWith<PayloadFileTooLarge> { files.loadRaw(over, max) }
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }

    @Test
    fun `a file that grows past the limit while it is read fails without truncating`() = runBlocking<Unit> {
        val small = dir.resolve("small.bin").also { it.writeBytes(ByteArray(10)) }
        val growing = PayloadFiles(budget, openInput = { endless() })
        assertFailsWith<PayloadFileTooLarge> { growing.loadRaw(small, 1_000) }
        assertEquals(0L, budget.used(ResourceKind.TRANSIENT_BYTES))
    }

    @Test
    fun `denied access is reported in both directions`() = runBlocking<Unit> {
        val path = dir.resolve("locked.bin").also { it.writeBytes(ByteArray(4)) }
        val denied = PayloadFiles(budget, openInput = { throw AccessDeniedException(it.toString()) }, openOutput = {
            throw AccessDeniedException(it.toString())
        })
        val read = assertFailsWith<PayloadFileException> { denied.loadRaw(path, max) }
        assertTrue("denied" in read.message!!, read.message)
        assertFailsWith<PayloadFileException> { denied.saveRaw(path, ByteArraySource(every(4))) }
        assertContentEquals(ByteArray(4), path.readBytes(), "the existing file stays")
    }

    @Test
    fun `a full disk leaves the previous file and no part file`() = runBlocking<Unit> {
        val dest = dir.resolve("dest.bin").also { it.writeBytes("before".encodeToByteArray()) }
        val full = PayloadFiles(budget, openOutput = { p -> failingAfter(Files.newOutputStream(p), 100_000) })
        val e = assertFailsWith<PayloadFileException> { full.saveRaw(dest, ByteArraySource(every(500_000))) }
        assertTrue("No space left" in e.message!!, e.message)
        assertEquals("before", dest.readBytes().decodeToString())
        assertEquals(listOf(dest), dir.listDirectoryEntries())
    }

    @Test
    fun `cancelling a save mid-write leaves the destination untouched`() = runBlocking<Unit> {
        val dest = dir.resolve("dest.bin").also { it.writeBytes("before".encodeToByteArray()) }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = object : ByteSource {
            override val size = 1_000_000
            override fun byteAt(index: Int): Byte = 0
            override fun copyRange(from: Int, to: Int): ByteArray {
                if (from > 0) {
                    started.complete(Unit)
                    runBlocking { release.await() }
                }
                return ByteArray(to - from)
            }
        }
        val save = async(Dispatchers.IO) { files.saveRaw(dest, source) }
        started.await()
        save.cancel()
        release.complete(Unit)
        save.join()
        assertEquals("before", dest.readBytes().decodeToString())
        assertFalse(dir.resolve("dest.bin.part").exists())
    }

    private fun endless() = object : InputStream() {
        override fun read() = 1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            b.fill(1, off, off + len)
            return len
        }
    }

    private fun failingAfter(out: OutputStream, limit: Int) = object : FilterOutputStream(out) {
        var written = 0
        override fun write(b: ByteArray, off: Int, len: Int) {
            written += len
            if (written > limit) throw IOException("No space left on device")
            out.write(b, off, len)
        }
    }
}
