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
 * Bounded JSON Lines export of runtime history (design §6). The record references are taken and held as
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
        return object : ExportJob {
            override val progress: StateFlow<ExportProgress> = progress.asStateFlow()

            override fun cancel() = job.cancel()
        }
    }

    private suspend fun run(request: ExportRequest, progress: MutableStateFlow<ExportProgress>) {
        val records = withContext(NonCancellable) { snapshot(request.scope) }
        try {
            progress.value = if (records.isEmpty()) {
                ExportProgress.NothingToExport(request.scope.path)
            } else {
                write(request, records, progress)
            }
        } finally {
            withContext(NonCancellable) { owner.withState { records.forEach { ledger.releaseRecord(it, Holder.EXPORT) } } }
            log.infof("Export of %s: %s", request.scope.path, outcome(progress.value))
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
            factory.createGenerator(open(part).buffered(BUFFER_BYTES)).use { g ->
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
            currentCoroutineContext().ensureActive()
            move(part, dest)
            return ExportProgress.Done(dest, records.size, unavailable)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { Files.deleteIfExists(part) }
            progress.value = ExportProgress.Cancelled(dest)
            throw e
        } catch (e: IOException) {
            Files.deleteIfExists(part)
            return ExportProgress.Failed(dest, reason(e))
        }
    }

    private fun move(part: Path, dest: Path) {
        try {
            Files.move(part, dest, ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(part, dest, REPLACE_EXISTING)
        }
    }

    private fun reason(e: IOException): String = when (e) {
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
