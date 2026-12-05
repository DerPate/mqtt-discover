package app.mqttdiscover.ui.publish

import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.core.grouped
import app.mqttdiscover.payload.PayloadEncoding
import app.mqttdiscover.payload.PayloadFileException
import app.mqttdiscover.payload.PayloadFiles
import app.mqttdiscover.publisher.DraftPayload
import app.mqttdiscover.workspace.WorkspaceIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * "Load payload from file…" and "Save original payload…" for one workspace (design §3.5). The workspace intent and the
 * draft ticket are taken before the chooser opens, so a file that arrives after the tab closed or the draft changed
 * is discarded instead of landing in the wrong draft. Choosers are injected; tests never open a native dialog.
 */
class PayloadFileController(
    private val publisher: PublisherController,
    private val files: PayloadFiles,
    private val scope: CoroutineScope,
    private val maxBytes: Int,
    private val localIntent: () -> WorkspaceIntent,
    private val isCurrent: (WorkspaceIntent) -> Boolean,
    private val chooseLoad: suspend () -> Path?,
    private val chooseSave: suspend (suggested: String) -> Path?,
    private val notify: (String) -> Unit,
) {
    private class Pending(val path: Path, val intent: WorkspaceIntent, val ticket: Long)

    private val pending = MutableStateFlow<Pending?>(null)

    /** File name waiting for "Replace the payload in this draft with the selected file?", or null. */
    val pendingReplace: StateFlow<String?> = pending.map { it?.path?.fileName?.toString() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun load() {
        val intent = localIntent()
        val ticket = publisher.payloadTicket
        scope.launch {
            val path = chooseLoad() ?: return@launch
            if (!isCurrent(intent)) return@launch
            val request = Pending(path, intent, ticket)
            val empty = (publisher.draft.value.payload as? DraftPayload.Text)?.text?.isEmpty() == true
            if (empty) read(request) else pending.value = request
        }
    }

    fun confirmReplace() {
        val request = pending.value ?: return
        pending.value = null
        scope.launch { read(request) }
    }

    fun cancelReplace() {
        pending.value = null
    }

    fun saveOriginal(record: MessageRecord) {
        val payload = record.payload ?: return
        val suggested = (record.topic.substringAfterLast('/').ifEmpty { "payload" }) + ".bin"
        scope.launch {
            val path = chooseSave(suggested) ?: return@launch
            try {
                files.saveRaw(path, payload)
                notify("Saved ${payload.size.grouped()} bytes to ${path.fileName}.")
            } catch (e: PayloadFileException) {
                notify(e.message.orEmpty())
            }
        }
    }

    private suspend fun read(request: Pending) {
        val payload = try {
            files.loadRaw(request.path, maxBytes)
        } catch (e: PayloadFileException) {
            if (isCurrent(request.intent)) notify(e.message.orEmpty())
            return
        }
        if (!isCurrent(request.intent)) return
        if (!publisher.replacePayload(payload, PayloadEncoding.HEX, request.ticket)) {
            notify("The draft changed while the file was loading. Nothing was replaced.")
        }
    }
}
