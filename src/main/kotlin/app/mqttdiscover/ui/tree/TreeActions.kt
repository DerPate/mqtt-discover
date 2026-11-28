package app.mqttdiscover.ui.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mqttdiscover.core.grouped
import app.mqttdiscover.export.ExportScope
import app.mqttdiscover.publisher.ClearBatch
import app.mqttdiscover.publisher.ClearTarget
import app.mqttdiscover.publisher.RetainedClearService
import app.mqttdiscover.runtime.StateOwner
import app.mqttdiscover.runtime.TopicScope
import app.mqttdiscover.ui.export.exportScopeOf
import app.mqttdiscover.ui.inspect.Clipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A pending confirmation: the frozen scope and the connection it was captured with (D28). */
data class ClearDialog(val topics: List<String>, val belowSelected: Int, val target: ClearTarget)

/** Tree context-menu actions (D28): scope on the state-owner thread, then the dialog, the batch or the clipboard. */
class TreeActions(
    private val stateOwner: StateOwner,
    private val clear: RetainedClearService,
    private val scope: CoroutineScope,
    private val notice: (String) -> Unit,
) {
    var dialog by mutableStateOf<ClearDialog?>(null)
        private set
    var hint by mutableStateOf<String?>(null)
        private set

    /** What "Export …" in the open menu exports; null for several nodes or while it is being computed (D33). */
    var menuExport by mutableStateOf<ExportScope?>(null)
        private set

    /** Topics in scope for the open menu; null while it is being computed. */
    var menuTopics by mutableStateOf<Int?>(null)
        private set

    fun openMenu(selected: Set<String>) {
        hint = null
        menuTopics = null
        menuExport = null
        scope.launch {
            menuExport = stateOwner.withState { exportScopeOf(index, selected) }
            val n = collect(selected).entries.size
            menuTopics = n
            hint = hint(n)
        }
    }

    fun clearRetained(selected: Set<String>) {
        val target = clear.captureTarget() ?: return
        scope.launch {
            val s = collect(selected)
            if (s.entries.isNotEmpty()) dialog = ClearDialog(s.topics, s.belowSelected, target)
        }
    }

    fun retry(finished: ClearBatch.Finished) {
        val target = retryTarget(clear.captureTarget(), finished) ?: return
        dialog = ClearDialog(finished.leftovers, 0, target)
    }

    fun confirm() {
        val d = dialog ?: return
        dialog = null
        if (!clear.start(d.target, d.topics)) notice("The connection changed. Nothing was sent.")
    }

    fun cancel() {
        dialog = null
    }

    fun copyLatest(selected: Set<String>) {
        scope.launch {
            val s = collect(selected)
            if (s.entries.isEmpty()) {
                notice("No topics with messages to copy.")
                return@launch
            }
            val r = withContext(Dispatchers.Default) { LatestCopy.format(s.entries) }
            withContext(Dispatchers.IO) { Clipboard.setText(r.text) }
            notice(LatestCopy.notice(r))
        }
    }

    private suspend fun collect(selected: Set<String>) = stateOwner.withState { TopicScope.collect(index, selected) }

    companion object {
        /** Retry the rest only on the environment the batch ran on, through the connection that is active now. */
        fun retryTarget(current: ClearTarget?, finished: ClearBatch.Finished): ClearTarget? =
            current?.takeIf { it.profileId == finished.target.profileId }

        fun hint(topics: Int): String = when (topics) {
            0 -> "No topics with messages"
            1 -> "1 topic"
            else -> "${topics.grouped()} topics including those below"
        }
    }
}
