package app.mqttdiscover.ui.connection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens

/** The gear button with the app-wide settings; for now the theme (D48). */
@Composable
internal fun SettingsButton(onPickTheme: (Theme) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundButton("Settings", { open = true }) { color -> Canvas(Modifier.size(15.dp)) { drawGear(color) } }
        if (open) SettingsMenu(onPickTheme) { open = false }
    }
}

/** Stays open after a pick, so themes can be compared; Esc or a click outside closes it. */
@Composable
private fun SettingsMenu(onPickTheme: (Theme) -> Unit, onDismiss: () -> Unit) {
    val below = with(LocalDensity.current) { 28.dp.roundToPx() }
    Popup(Alignment.TopEnd, IntOffset(0, below), onDismiss, PopupProperties(focusable = true)) {
        val focus = LocalFocusManager.current
        val current = remember { FocusRequester() }
        LaunchedEffect(Unit) { current.requestFocus() }
        val shape = RoundedCornerShape(5.dp)
        Column(
            Modifier.width(210.dp).background(Tokens.panel, shape).border(1.dp, Tokens.border, shape).padding(vertical = 4.dp)
                .testTag("settings:menu").onKeyEvent { onMenuKey(it, focus, onDismiss) },
        ) {
            Text(
                "Theme",
                color = Tokens.muted,
                fontSize = Tokens.hintSize,
                fontWeight = FontWeight.SemiBold,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 3.dp),
            )
            // The hover and focus highlight takes this color; the default black is invisible on a dark panel.
            CompositionLocalProvider(LocalContentColor provides Tokens.text) {
                for (theme in Theme.entries) {
                    val selected = theme == Tokens.theme
                    ThemeEntry(theme, selected, if (selected) Modifier.focusRequester(current) else Modifier) { onPickTheme(theme) }
                }
            }
        }
    }
}

@Composable
private fun ThemeEntry(theme: Theme, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
            .testTag("settings:theme:${theme.name}").padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(18.dp)) {
            if (selected) Text("✓", color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
        }
        Text(theme.label, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}

private fun onMenuKey(event: KeyEvent, focus: FocusManager, onDismiss: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    return when (event.key) {
        Key.DirectionDown -> focus.moveFocus(FocusDirection.Next)

        Key.DirectionUp -> focus.moveFocus(FocusDirection.Previous)

        Key.Escape -> {
            onDismiss()
            true
        }

        else -> false
    }
}

private const val GRID = 24f
private const val TEETH = 8
private const val FULL_TURN = 360f

/** The mockup's gear on its 24-unit grid: a thick ring with eight teeth. */
private fun DrawScope.drawGear(color: Color) {
    val unit = size.minDimension / GRID
    drawCircle(color, radius = 5.5f * unit, style = Stroke(width = 3.5f * unit))
    repeat(TEETH) { i ->
        rotate(i * FULL_TURN / TEETH) {
            drawLine(color, center.copy(y = 1.5f * unit), center.copy(y = 5.5f * unit), strokeWidth = 4.4f * unit)
        }
    }
}
