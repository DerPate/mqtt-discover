package app.mqttdiscover.ui.tree

import androidx.compose.ui.input.key.Key
import app.mqttdiscover.runtime.RowSummary

sealed interface TreeAction {
    data class Select(val path: String) : TreeAction
    data class Toggle(val path: String, val expand: Boolean) : TreeAction
}

/** Tree keyboard model as in the agreed mockup: ↑/↓ move, → expands then enters, ← collapses then goes to the parent. */
object TreeKeyboard {
    fun action(key: Key, rows: List<RowSummary>, selected: String?): TreeAction? {
        if (rows.isEmpty()) return null
        val i = rows.indexOfFirst { it.path == selected }
        if (i < 0) return if (key == Key.DirectionDown || key == Key.DirectionUp) TreeAction.Select(rows.first().path) else null
        val row = rows[i]
        return when (key) {
            Key.DirectionDown -> rows.getOrNull(i + 1)?.let { TreeAction.Select(it.path) }

            Key.DirectionUp -> rows.getOrNull(i - 1)?.let { TreeAction.Select(it.path) }

            Key.DirectionRight -> when {
                !row.hasChildren -> null
                !row.expanded -> TreeAction.Toggle(row.path, true)
                else -> rows.getOrNull(i + 1)?.let { TreeAction.Select(it.path) }
            }

            Key.DirectionLeft -> when {
                row.hasChildren && row.expanded -> TreeAction.Toggle(row.path, false)
                row.depth > 1 -> TreeAction.Select(parentPath(row))
                else -> null
            }

            else -> null
        }
    }

    /** Works for empty segments too: the parent path is the row path minus "/" + segment. */
    fun parentPath(row: RowSummary): String = row.path.substring(0, row.path.length - row.segment.length - 1)
}
