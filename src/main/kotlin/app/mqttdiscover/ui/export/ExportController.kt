package app.mqttdiscover.ui.export

import app.mqttdiscover.core.grouped
import app.mqttdiscover.export.ExportJob
import app.mqttdiscover.export.ExportMode
import app.mqttdiscover.export.ExportNames
import app.mqttdiscover.export.ExportProgress
import app.mqttdiscover.export.ExportRequest
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.export.ExportSource
import app.mqttdiscover.runtime.StatusCounters
import app.mqttdiscover.runtime.TopicIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.time.Clock

/** The export dialog, then progress and result in the status strip (D33, mockup). */
sealed interface ExportUiState {
    data object Idle : ExportUiState
    data class Dialog(val scope: ExportScope, val records: Int) : ExportUiState
    data class Running(val path: String, val written: Int, val total: Int) : ExportUiState
    data class Finished(val text: String, val warn: Boolean, val file: Path?) : ExportUiState
}

/**
 * Drives one export at a time: [open] shows the dialog for a scope, [start] asks for the destination through the
 * native save dialog ([chooseFile], with a suggested name) and runs the export; closing the save dialog keeps the
 * export dialog open and starts nothing.
 */
class ExportController(
    private val startExport: (ExportRequest) -> ExportJob,
    private val scope: CoroutineScope,
    private val count: suspend (ExportScope) -> Int,
    private val chooseFile: suspend (suggested: String) -> Path?,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val _state = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val state: StateFlow<ExportUiState> = _state.asStateFlow()

    private var job: ExportJob? = null
    private var watcher: Job? = null

    fun open(target: ExportScope) {
        if (_state.value is ExportUiState.Running) return
        scope.launch { _state.value = ExportUiState.Dialog(target, count(target)) }
    }

    /** The suggested file name for [mode] in the open dialog. */
    fun fileName(mode: ExportMode, source: ExportSource?): String? {
        val d = _state.value as? ExportUiState.Dialog ?: return null
        return ExportNames.defaultFileName(d.scope, mode, source?.profileName, clock.instant())
    }

    fun start(mode: ExportMode, source: ExportSource?, gaps: StatusCounters?) {
        val d = _state.value as? ExportUiState.Dialog ?: return
        val suggested = fileName(mode, source) ?: return
        scope.launch {
            val dest = chooseFile(suggested) ?: return@launch
            val sharing = mode == ExportMode.SHARING
            val j = startExport(ExportRequest(d.scope, mode, dest, source.takeIf { sharing }, gaps.takeIf { sharing }))
            job = j
            _state.value = ExportUiState.Running(d.scope.path, 0, 0)
            watcher = scope.launch {
                j.progress.collect { p ->
                    _state.value = when (p) {
                        is ExportProgress.Running -> ExportUiState.Running(d.scope.path, p.written, p.total)
                        is ExportProgress.Done -> ExportUiState.Finished(text(p), p.payloadsUnavailable > 0, p.path)
                        else -> ExportUiState.Finished(text(p), warn = true, file = null)
                    }
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Closes the dialog or the finished result line. */
    fun dismiss() {
        if (_state.value is ExportUiState.Running) return
        watcher?.cancel()
        _state.value = ExportUiState.Idle
    }

    companion object {
        fun text(p: ExportProgress): String = when (p) {
            is ExportProgress.Done -> {
                val n = p.payloadsUnavailable
                "Exported ${p.records.grouped()} records to ${p.path.fileName}." +
                    if (n > 0) " ${n.grouped()} payloads were no longer available and are marked payloadRetained=false." else ""
            }

            is ExportProgress.Failed -> "Export failed: ${p.message}. Nothing was written to ${p.path.fileName}."

            is ExportProgress.Cancelled -> "Export cancelled. Nothing was written to ${p.path.fileName}."

            is ExportProgress.NothingToExport -> "Nothing to export: ${p.path} has no messages in history."

            is ExportProgress.Running -> "Exporting: ${p.written.grouped()} of ${p.total.grouped()}…"
        }
    }
}

/**
 * Which export the tree menu offers for [selected] (D33): a node without children exports its own messages
 * ("Export messages…"), any other single node its subtree ("Export subtree…"); several nodes offer none.
 */
fun exportScopeOf(index: TopicIndex, selected: Set<String>): ExportScope? {
    val path = selected.singleOrNull() ?: return null
    val node = index.find(path) ?: return null
    return if (node.children.isEmpty()) ExportScope.Topic(path) else ExportScope.Subtree(path)
}
