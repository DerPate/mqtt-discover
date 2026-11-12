package app.mqttdiscover.ui.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Tree multi-selection (D28). [anchor] is the most recently clicked row; Inspect shows it. */
class TreeSelection {
    var anchor by mutableStateOf<String?>(null)
        private set
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    fun click(path: String, ctrl: Boolean, shift: Boolean, visible: List<String>) {
        val from = visible.indexOf(anchor)
        val to = visible.indexOf(path)
        when {
            ctrl -> {
                selected = if (path in selected) selected - path else selected + path
                anchor = path
            }

            shift && from >= 0 && to >= 0 -> selected = visible.subList(minOf(from, to), maxOf(from, to) + 1).toSet()

            else -> select(path)
        }
    }

    fun rightClick(path: String) {
        if (path !in selected) select(path)
    }

    fun reduceToAnchor() {
        selected = setOfNotNull(anchor)
    }

    fun clear() {
        anchor = null
        selected = emptySet()
    }

    private fun select(path: String) {
        anchor = path
        selected = setOf(path)
    }
}
