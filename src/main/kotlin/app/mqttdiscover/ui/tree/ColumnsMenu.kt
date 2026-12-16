package app.mqttdiscover.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.ui.AppCheckbox
import app.mqttdiscover.ui.Hint
import app.mqttdiscover.ui.ToolButton
import app.mqttdiscover.ui.theme.Tokens
import app.mqttdiscover.ui.tour.TourStop
import app.mqttdiscover.ui.tour.tourTarget
import kotlin.math.roundToInt

/** The user's column choices for one tree (D47); [keep] saves them with the profile [profileName]. */
class TreeColumnsControl(
    val layout: TreeLayout,
    val onLayoutChange: (TreeLayout) -> Unit,
    val keep: Boolean,
    val onKeepChange: (Boolean) -> Unit,
    val profileName: String,
    /** False for the tour's sample workspace, which stores nothing (D45): the menu shows no Keep box. */
    val canKeep: Boolean = true,
)

private val LABELS = listOf(
    TreeColumn.TOPICS to "Topics",
    TreeColumn.MESSAGES to "Messages",
    TreeColumn.LAST to "Last",
    TreeColumn.PREVIEW to "Payload preview",
)

/**
 * The Columns ▾ menu at [offset] from its anchor; ticking a box applies at once and leaves it open. Opened by the tour
 * it is not [focusable], so the tour keeps its keys.
 */
@Composable
internal fun ColumnsMenuPopup(
    control: TreeColumnsControl,
    offset: IntOffset,
    focusable: Boolean = true,
    /** The menu's bounds in the window while it shows, null once it closes; the tour spotlights it (D47). */
    onBounds: (Rect?) -> Unit = {},
    onDismiss: () -> Unit,
) {
    DisposableEffect(Unit) { onDispose { onBounds(null) } }
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = focusable)) {
        Column(
            Modifier.width(260.dp).background(Tokens.panel, RoundedCornerShape(5.dp))
                .border(1.dp, Tokens.line, RoundedCornerShape(5.dp)).padding(vertical = 4.dp).testTag("columns:menu")
                .onGloballyPositioned { onBounds(it.boundsInWindow()) },
        ) {
            CheckEntry("Topic", "columns:box:TOPIC", checked = true, enabled = false) {}
            val layout = control.layout
            for ((column, label) in LABELS) {
                CheckEntry(label, "columns:box:${column.name}", checked = column !in layout.off) { on ->
                    control.onLayoutChange(layout.copy(off = if (on) layout.off - column else layout.off + column))
                }
            }
            HorizontalDivider(color = Tokens.line, modifier = Modifier.padding(vertical = 4.dp))
            WidthRow(layout.topicWidthDp) {
                control.onLayoutChange(layout.copy(topicWidthDp = null))
                onDismiss()
            }
            if (control.canKeep) {
                HorizontalDivider(color = Tokens.line, modifier = Modifier.padding(vertical = 4.dp))
                CheckEntry("Keep this layout after restart", "columns:keep", checked = control.keep, onChange = control.onKeepChange)
                Text(
                    if (control.keep) {
                        "Columns and Topic width are saved with the profile ${control.profileName}."
                    } else {
                        "Off: every start begins with all columns and automatic width."
                    },
                    color = Tokens.faint,
                    fontSize = Tokens.hintSize,
                    fontFamily = Tokens.uiFont,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** The Topic width as it is, with an Automatic button only when a width is set (user feedback 2026-12-16). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidthRow(widthDp: Int?, onAutomatic: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (widthDp == null) {
            Text("Topic width: automatic", color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
            Hint("· drag the line after Topic")
        } else {
            Text("Topic width: $widthDp dp", color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
            Spacer(Modifier.weight(1f))
            ToolButton("Automatic", onAutomatic, Modifier.testTag("columns:auto"))
        }
    }
}

/**
 * An invisible box over [window] (window coordinates) that the tour spotlights for [stop]: the columns stop covers the
 * search line, the header and the open menu, which is a popup of its own and would otherwise sit under the dim layer.
 */
@Composable
internal fun TourSpot(stop: TourStop, window: Rect, origin: Offset) {
    if (window.isEmpty) return
    val density = LocalDensity.current
    Box(
        Modifier.offset { IntOffset((window.left - origin.x).roundToInt(), (window.top - origin.y).roundToInt()) }
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .requiredSize(with(density) { window.width.toDp() }, with(density) { window.height.toDp() })
            .tourTarget(stop),
    )
}

@Composable
private fun CheckEntry(text: String, tag: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Checkbox) { onChange(!checked) }
            .testTag(tag).padding(horizontal = 14.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppCheckbox(checked, null, enabled = enabled)
        Text(text, color = if (enabled) Tokens.text else Tokens.faint, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}
