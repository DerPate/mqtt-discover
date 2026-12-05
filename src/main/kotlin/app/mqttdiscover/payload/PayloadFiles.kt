package app.mqttdiscover.payload

import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.core.Payload
import app.mqttdiscover.core.grouped
import app.mqttdiscover.workspace.AppResourceBudget
import app.mqttdiscover.workspace.ResourceKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.coroutines.cancellation.CancellationException

/** A payload file could not be read or written; [message] is shown to the user. */
open class PayloadFileException(message: String, cause: Throwable? = null) : IOException(message, cause)

class PayloadFileTooLarge(limit: Int) : PayloadFileException("Payload files are limited to ${limit.grouped()} bytes.")

/**
 * Raw payload bytes to and from files (design §3.5). Reading never allocates past `maxBytes + 1` and every buffer is
 * reserved from the application's transient envelope (D34); a file that grows beyond the limit while it is read
 * fails instead of being truncated. Saving writes a `.part` sibling and replaces the destination only after success.
 */
class PayloadFiles(
    private val budget: AppResourceBudget? = null,
    private val openInput: (Path) -> InputStream = { Files.newInputStream(it) },
    private val openOutput: (Path) -> OutputStream = { Files.newOutputStream(it) },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun loadRaw(path: Path, maxBytes: Int): Payload = withContext(io) {
        val lease = TransientLease(budget)
        try {
            val announced = Files.size(path)
            if (announced > maxBytes) throw PayloadFileTooLarge(maxBytes)
            openInput(path).use { input -> read(input, announced.toInt(), maxBytes, lease) }
        } catch (e: PayloadFileException) {
            throw e
        } catch (e: IOException) {
            throw PayloadFileException("Could not read the selected file: ${reason(e)}.", e)
        } finally {
            lease.close()
        }
    }

    suspend fun saveRaw(path: Path, source: ByteSource): Unit = withContext(io) {
        val part = path.resolveSibling("${path.fileName}.part")
        try {
            Files.deleteIfExists(part)
            openOutput(part).use { out ->
                var from = 0
                while (from < source.size) {
                    ensureActive()
                    val to = minOf(source.size, from + CHUNK)
                    out.write(source.copyRange(from, to))
                    from = to
                }
            }
            ensureActive()
            move(part, path)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { deleteQuietly(part) }
            throw e
        } catch (e: IOException) {
            deleteQuietly(part)
            throw PayloadFileException("The payload could not be saved: ${reason(e)}.", e)
        }
    }

    private suspend fun read(input: InputStream, announced: Int, maxBytes: Int, lease: TransientLease): Payload {
        lease.hold(announced.toLong())
        var buf = ByteArray(announced)
        var n = 0
        var done = false
        while (!done) {
            currentCoroutineContext().ensureActive()
            if (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) done = true else n += r
            } else {
                // Full: one more byte means the file is longer than announced (it grew, or its size was unknown).
                val extra = input.read()
                if (extra < 0) {
                    done = true
                } else {
                    if (n + 1 > maxBytes) throw PayloadFileTooLarge(maxBytes)
                    buf = grow(buf, maxBytes, lease)
                    buf[n++] = extra.toByte()
                }
            }
        }
        if (n == buf.size) return Payload.takeOwnership(buf)
        lease.hold(buf.size.toLong() + n)
        return Payload.takeOwnership(buf.copyOf(n))
    }

    private fun grow(buf: ByteArray, maxBytes: Int, lease: TransientLease): ByteArray {
        val next = minOf(maxBytes.toLong(), maxOf(buf.size * 2L, CHUNK.toLong())).toInt()
        lease.hold(buf.size.toLong() + next)
        return buf.copyOf(next).also { lease.hold(next.toLong()) }
    }

    private fun move(part: Path, dest: Path) {
        try {
            Files.move(part, dest, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(part, dest, REPLACE_EXISTING)
        }
    }

    private fun deleteQuietly(part: Path) {
        try {
            Files.deleteIfExists(part)
        } catch (_: IOException) {
            // Best effort: the failure being reported matters more than a leftover part file.
        }
    }

    private fun reason(e: IOException): String = when (e) {
        is AccessDeniedException -> "access to ${e.file} was denied"
        is NoSuchFileException -> "${e.file} does not exist"
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Transient bytes this read holds; [hold] moves to a new total, [close] returns all of it. */
    private class TransientLease(private val budget: AppResourceBudget?) : AutoCloseable {
        private var held = 0L

        fun hold(total: Long) {
            val more = total - held
            if (budget != null && more > 0 && !budget.tryAcquire(ResourceKind.TRANSIENT_BYTES, more)) {
                throw PayloadFileException("There isn’t enough memory to load this file right now.")
            }
            if (more < 0) budget?.release(ResourceKind.TRANSIENT_BYTES, -more)
            held = total
        }

        override fun close() = hold(0)
    }

    private companion object {
        const val CHUNK = 65_536
    }
}
