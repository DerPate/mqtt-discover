package app.mqttdiscover.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.mqttdiscover.profiles.TreeColumn
import app.mqttdiscover.profiles.TreeLayout
import app.mqttdiscover.ui.AppCheckbox
import app.mqttdiscover.ui.theme.Tokens

/** The user's column choices for one tree (D47); [keep] saves them with the profile [profileName]. */
class TreeColumnsControl(
    val layout: TreeLayout,
    val onLayoutChange: (TreeLayout) -> Unit,
    val keep: Boolean,
    val onKeepChange: (Boolean) -> Unit,
    val profileName: String,
)

private val LABELS = listOf(
    TreeColumn.TOPICS to "Topics",
    TreeColumn.MESSAGES to "Messages",
    TreeColumn.LAST to "Last",
    TreeColumn.PREVIEW to "Payload preview",
)

/** The Columns ▾ menu at [offset] from its anchor; ticking a box applies at once and leaves it open. */
@Composable
internal fun ColumnsMenuPopup(control: TreeColumnsControl, offset: IntOffset, onDismiss: () -> Unit) {
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.width(260.dp).background(Tokens.panel, RoundedCornerShape(5.dp))
                .border(1.dp, Tokens.line, RoundedCornerShape(5.dp)).padding(vertical = 4.dp).testTag("columns:menu"),
        ) {
            CheckEntry("Topic", "columns:box:TOPIC", checked = true, enabled = false) {}
            val layout = control.layout
            for ((column, label) in LABELS) {
                CheckEntry(label, "columns:box:${column.name}", checked = column !in layout.off) { on ->
                    control.onLayoutChange(layout.copy(off = if (on) layout.off - column else layout.off + column))
                }
            }
            HorizontalDivider(color = Tokens.line, modifier = Modifier.padding(vertical = 4.dp))
            MenuEntry("Automatic Topic width", "columns:auto", layout.topicWidthDp != null) {
                control.onLayoutChange(layout.copy(topicWidthDp = null))
                onDismiss()
            }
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
