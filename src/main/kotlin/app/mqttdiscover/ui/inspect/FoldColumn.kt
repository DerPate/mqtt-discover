package app.mqttdiscover.ui.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mqttdiscover.payload.RowIndex
import app.mqttdiscover.ui.Tooltip
import app.mqttdiscover.ui.Triangle
import app.mqttdiscover.ui.theme.Tokens

internal val FOLD_COLUMN = 18.dp

/** The column between line number and text: a triangle where a block opens (D49). */
@Composable
internal fun FoldColumn(folding: JsonFolding, index: RowIndex, row: Int) {
    Box(Modifier.width(FOLD_COLUMN).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
        val line = index.lineOfRow[row]
        val block = if (index.firstRowOfLine(line) == row) folding.blocks.blockAtLine(line) else -1
        if (block >= 0) {
            // A long key wraps; the fold belongs to the line's last row.
            val folded = folding.rows.foldAt(index.firstRowOfLine(line + 1) - 1) >= 0
            Tooltip("${if (folded) "Expand" else "Collapse"} · Shift+click: with everything inside") {
                FoldToggle(folded, folding.blocks.sizeLabel(block)) { inside -> folding.set(block, !folded, inside) }
            }
        }
    }
}

/** Shift+click passes true: the block with everything inside it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FoldToggle(folded: Boolean, size: String, onToggle: (inside: Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shift = remember { booleanArrayOf(false) }
    Box(
        Modifier.size(16.dp, 18.dp)
            .background(if (hovered) Tokens.hover else Color.Transparent, RoundedCornerShape(3.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .onPointerEvent(PointerEventType.Release, PointerEventPass.Initial) { shift[0] = it.keyboardModifiers.isShiftPressed }
            .clickable(interaction, indication = null, role = Role.Button) {
                onToggle(shift[0])
                shift[0] = false
            }
            .semantics { contentDescription = "${if (folded) "Expand" else "Collapse"} $size" }
            .testTag("fold"),
        contentAlignment = Alignment.Center,
    ) {
        Triangle(!folded, if (hovered) Tokens.text else Tokens.muted, Modifier.size(8.dp))
    }
}
