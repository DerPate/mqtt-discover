package app.mqttdiscover.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CheckboxColors
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.Tokens

/** What Material 3's Checkbox keeps private: box size, corner radius and line widths. */
@Immutable
data class AppCheckboxStyle(val size: Dp = 16.dp, val cornerRadius: Dp = 4.dp, val borderWidth: Dp = 1.dp, val checkmarkWidth: Dp = 1.5.dp)

object AppCheckboxDefaults {
    /** Material's checkbox colours from the theme; unchecked, the box looks like a text field. */
    @Composable
    fun colors(): CheckboxColors = CheckboxDefaults.colors(uncheckedColor = Tokens.line).copy(uncheckedBoxColor = Tokens.bg)
}

/**
 * A checkbox with Material 3's API and colours, drawn to the app's [AppCheckboxStyle].
 *
 * With [onCheckedChange] `null` the box only draws: put it in a row that is `toggleable` itself, so a click on
 * the label toggles too and the box adds no touch target of its own.
 */
@Composable
fun AppCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: CheckboxColors = AppCheckboxDefaults.colors(),
    style: AppCheckboxStyle = AppCheckboxStyle(),
    interactionSource: MutableInteractionSource? = null,
) {
    val toggle = if (onCheckedChange != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = style.size),
                onValueChange = onCheckedChange,
            )
    } else {
        Modifier
    }
    Canvas(modifier.then(toggle).size(style.size)) {
        val box = colors.box(enabled, checked)
        val border = colors.border(enabled, checked)
        drawBox(box, border, style.cornerRadius.toPx(), style.borderWidth.toPx())
        if (checked) drawCheckmark(colors.checkedCheckmarkColor, style.checkmarkWidth.toPx())
    }
}

/** A checkbox with a label; the whole row is the toggle. */
@Composable
fun Check(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppCheckbox(checked, onCheckedChange = null)
        Text(label, color = Tokens.text, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}

// CheckboxColors picks its state colours in internal functions, so the same choice is made here from its fields.
private fun CheckboxColors.box(enabled: Boolean, checked: Boolean): Color = when {
    enabled && checked -> checkedBoxColor
    enabled -> uncheckedBoxColor
    checked -> disabledCheckedBoxColor
    else -> disabledUncheckedBoxColor
}

private fun CheckboxColors.border(enabled: Boolean, checked: Boolean): Color = when {
    enabled && checked -> checkedBorderColor
    enabled -> uncheckedBorderColor
    checked -> disabledBorderColor
    else -> disabledUncheckedBorderColor
}

private fun DrawScope.drawBox(fill: Color, border: Color, radius: Float, borderWidth: Float) {
    drawRoundRect(fill, cornerRadius = CornerRadius(radius))
    val inset = borderWidth / 2
    drawRoundRect(
        border,
        topLeft = Offset(inset, inset),
        size = Size(size.width - borderWidth, size.height - borderWidth),
        cornerRadius = CornerRadius((radius - inset).coerceAtLeast(0f)),
        style = Stroke(borderWidth),
    )
}

/** The tick in Material's proportions of the box. */
private fun DrawScope.drawCheckmark(color: Color, width: Float) {
    val tick = Path().apply {
        moveTo(size.width * 0.25f, size.height * 0.5f)
        lineTo(size.width * 0.42f, size.height * 0.67f)
        lineTo(size.width * 0.75f, size.height * 0.34f)
    }
    drawPath(tick, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
