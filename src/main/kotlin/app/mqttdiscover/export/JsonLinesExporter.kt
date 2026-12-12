package app.mqttdiscover.export

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.runtime.Holder
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.releaseRecord
import app.mqttdiscover.runtime.retainRecord
import com.fasterxml.jackson.core.JsonFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jboss.logging.Logger
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.time.Clock

/**
 * Bounded JSON Lines or Markdown (D41) export of runtime history (design §6). The record references are taken and held as
 * [Holder.EXPORT] in one state-owner call; the file is written on [io] to `<destination>.part` and moved into place,
 * and a failed or cancelled export removes the part file, so the destination never holds half an export.
 */
class JsonLinesExporter(
    private val owner: StateOwner,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: Clock = Clock.systemUTC(),
    private val open: (Path) -> OutputStream = { Files.newOutputStream(it, CREATE_NEW, WRITE) },
) {
    private val factory = JsonFactory()

    fun start(request: ExportRequest): ExportJob {
        val progress = MutableStateFlow<ExportProgress>(ExportProgress.Running(0, 0))
        val job = scope.launch(io) { run(request, progress) }
        // A job cancelled before it ran, or one that died on an unexpected error, still ends in a final state, so the
        // status strip never stays on "Exporting…" (review finding, slice 5).
        job.invokeOnCompletion { cause ->
            if (progress.value !is ExportProgress.Running) return@invokeOnCompletion
            progress.value = when (cause) {
                null, is CancellationException -> ExportProgress.Cancelled(request.destination)
                else -> ExportProgress.Failed(request.destination, cause.message ?: cause.javaClass.simpleName)
            }
        }
        return object : ExportJob {
            override val progress: StateFlow<ExportProgress> = progress.asStateFlow()

            override fun cancel() = job.cancel()
        }
    }

    private suspend fun run(request: ExportRequest, progress: MutableStateFlow<ExportProgress>) {
        val records = withContext(NonCancellable) { snapshot(request.scope) }
        var result: ExportProgress? = null
        try {
            result = if (records.isEmpty()) {
                ExportProgress.NothingToExport(request.scope.path)
            } else {
                write(request, records, progress)
            }
        } finally {
            // Release before the final state is published: whoever sees the export end must find the records released.
            // A cancelled export gets its final state from start()'s completion handler, which runs after this.
            withContext(NonCancellable) { owner.withState { records.forEach { ledger.releaseRecord(it, Holder.EXPORT) } } }
            result?.let { progress.value = it }
            log.infof("Export of %s: %s", request.scope.path, result?.let(::outcome) ?: "cancelled")
        }
    }

    private suspend fun snapshot(s: ExportScope): List<MessageRecord> = owner.withState {
        val records = when (s) {
            is ExportScope.Topic -> history.forTopic(s.path).asReversed()
            is ExportScope.Subtree -> history.recordsUnder(s.path)
        }
        records.forEach { ledger.retainRecord(it, Holder.EXPORT) }
        records
    }

    private suspend fun write(
        request: ExportRequest,
        records: List<MessageRecord>,
        progress: MutableStateFlow<ExportProgress>,
    ): ExportProgress {
        val dest = request.destination
        val part = dest.resolveSibling("${dest.fileName}.part")
        var unavailable = 0
        try {
            Files.deleteIfExists(part)
            // The stream has its own use, so the file handle is closed even when the writer's flush fails on close.
            open(part).buffered(BUFFER_BYTES).use { out ->
                unavailable = if (request.mode == ExportMode.SHARING_MARKDOWN) {
                    writeMarkdown(out, request, records, progress)
                } else {
                    writeJsonLines(out, request, records, progress)
                }
            }
            currentCoroutineContext().ensureActive()
            move(part, dest)
            return ExportProgress.Done(dest, records.size, unavailable)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { deletePart(part) }
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            // Any failure, not only I/O, must end the export with a message instead of leaving it running.
            deletePart(part)
            return ExportProgress.Failed(dest, reason(e))
        }
    }

    /** Returns the number of records whose payload was no longer held. */
    private suspend fun writeJsonLines(
        out: OutputStream,
        request: ExportRequest,
        records: List<MessageRecord>,
        progress: MutableStateFlow<ExportProgress>,
    ): Int {
        var unavailable = 0
        factory.createGenerator(out).use { g ->
            g.setRootValueSeparator(null)
            if (request.mode == ExportMode.SHARING) {
                ExportLines.header(g, request, records, clock.instant())
                g.writeRaw('\n')
            }
            records.forEachIndexed { i, r ->
                currentCoroutineContext().ensureActive()
                if (!ExportLines.message(g, r)) unavailable++
                g.writeRaw('\n')
                progress.value = ExportProgress.Running(i + 1, records.size)
            }
        }
        return unavailable
    }

    /** Returns the number of records whose payload was no longer held. */
    private suspend fun writeMarkdown(
        out: OutputStream,
        request: ExportRequest,
        records: List<MessageRecord>,
        progress: MutableStateFlow<ExportProgress>,
    ): Int {
        var unavailable = 0
        out.writer(Charsets.UTF_8).use { w ->
            ExportMarkdown.header(w, request, records, clock.instant())
            records.forEachIndexed { i, r ->
                currentCoroutineContext().ensureActive()
                if (!ExportMarkdown.message(w, r)) unavailable++
                progress.value = ExportProgress.Running(i + 1, records.size)
            }
        }
        return unavailable
    }

    private fun move(part: Path, dest: Path) {
        try {
            Files.move(part, dest, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(part, dest, REPLACE_EXISTING)
        }
    }

    /** Best effort: a part file that can't be deleted must not turn a reported failure into a stuck export. */
    private fun deletePart(part: Path) {
        try {
            Files.deleteIfExists(part)
        } catch (e: IOException) {
            log.warnf("Export part file %s could not be deleted: %s", part.fileName, e.message)
        }
    }

    private fun reason(e: Exception): String = when (e) {
        is AccessDeniedException -> "access to ${e.file} was denied"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun outcome(p: ExportProgress): String = when (p) {
        is ExportProgress.Done -> "${p.records} records written, ${p.payloadsUnavailable} payloads unavailable"
        is ExportProgress.Failed -> "failed: ${p.message}"
        is ExportProgress.Cancelled -> "cancelled"
        is ExportProgress.NothingToExport -> "nothing to export"
        is ExportProgress.Running -> "running"
    }

    private companion object {
        val log: Logger = Logger.getLogger(JsonLinesExporter::class.java)
        const val BUFFER_BYTES = 65_536
    }
}
