package app.mqttdiscover.ui.inspect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.mqttdiscover.payload.FoldedRows
import app.mqttdiscover.payload.JsonBlocks
import app.mqttdiscover.payload.JsonFolds
import app.mqttdiscover.payload.PayloadView

/** What is folded in the selected topic's JSON (D49); kept while its messages change, reset for another topic. */
class JsonFoldState {
    var folds by mutableStateOf(JsonFolds())

    /** The query whose first match was already opened: folding it again must last when the next message arrives. */
    internal var revealed = ""

    fun reset() {
        folds = JsonFolds()
        revealed = ""
    }
}

/** The shown text's blocks and the rows its folds leave visible. */
class JsonFolding(val blocks: JsonBlocks, val rows: FoldedRows, private val state: JsonFoldState) {
    fun set(block: Int, folded: Boolean, inside: Boolean) {
        state.folds = state.folds.set(blocks, block, folded, inside)
    }

    fun toggleAll() {
        state.folds = if (rows.anyFolded) JsonFolds() else JsonFolds.COLLAPSED
    }

    /** Opens the blocks around the first match in [line], once per search; clearing the field ends the search. */
    fun reveal(line: Int?, query: String) {
        if (state.revealed == query) return
        state.revealed = query
        if (line != null) state.folds = state.folds.reveal(blocks, line)
    }
}

/** Null when [view] has nothing to fold. */
@Composable
fun rememberFolding(view: PayloadView, state: JsonFoldState): JsonFolding? {
    val ready = view as? PayloadView.Ready
    val blocks = ready?.blocks ?: return null
    val folds = state.folds
    return remember(blocks, ready.index, folds, state) { JsonFolding(blocks, FoldedRows.of(blocks, ready.index, folds), state) }
}

/** "3 keys", "1 item". */
internal fun JsonBlocks.sizeLabel(block: Int): String {
    val size = size(block)
    return "$size ${if (isArray(block)) "item" else "key"}${if (size == 1) "" else "s"}"
}
