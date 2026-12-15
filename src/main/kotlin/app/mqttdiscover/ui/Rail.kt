package app.mqttdiscover.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.Tokens

/** A folded region (D44): a 26-dp strip with ▶ and its [label] written top to bottom; clicking anywhere unfolds it. */
@Composable
fun Rail(label: String, tag: String, contentDescription: String, onUnfold: () -> Unit, background: Color = Tokens.panel) {
    Column(
        Modifier.width(26.dp).fillMaxHeight().background(background)
            .clickable(role = Role.Button, onClick = onUnfold)
            .semantics { this.contentDescription = contentDescription }
            .testTag(tag)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("▶", color = Tokens.muted, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
        Text(
            label,
            color = Tokens.muted,
            fontSize = Tokens.hintSize,
            fontFamily = Tokens.uiFont,
            softWrap = false,
            modifier = Modifier.vertical(),
        )
    }
}

/** Lays the text out sideways: measured unrotated, then placed turned by 90° in a box with swapped sides. */
private fun Modifier.vertical() = layout { measurable, _ ->
    val p = measurable.measure(Constraints())
    layout(p.height, p.width) {
        p.placeWithLayer(-(p.width - p.height) / 2, (p.width - p.height) / 2) { rotationZ = QUARTER_TURN }
    }
}

private const val QUARTER_TURN = 90f

/** ◀ in a region's header: folds it to its [Rail]. */
@Composable
fun FoldButton(tag: String, contentDescription: String, onFold: () -> Unit) {
    ToolButton(
        "◀",
        onFold,
        Modifier.testTag(tag).semantics { this.contentDescription = contentDescription },
        sidePadding = 6.dp,
    )
}
