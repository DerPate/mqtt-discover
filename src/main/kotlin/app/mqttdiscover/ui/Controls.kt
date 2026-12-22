package app.mqttdiscover.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mqttdiscover.ui.theme.Tokens

private val corner = RoundedCornerShape(4.dp)

@Composable
fun ToolButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    sidePadding: Dp = 10.dp,
    tint: Color? = null,
) {
    val bg = when {
        !enabled -> Tokens.panel
        primary -> Tokens.accent
        tint != null -> Color.Transparent
        else -> Tokens.hover
    }
    val outline = when {
        primary -> Tokens.accent
        tint != null -> tint.copy(alpha = TINT_OUTLINE_ALPHA)
        else -> Tokens.line
    }
    Box(
        modifier
            .background(bg, corner)
            .border(1.dp, outline, corner)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = sidePadding, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val color = when {
            !enabled -> Tokens.faint
            tint != null -> tint
            primary -> Tokens.onAccent
            else -> Tokens.text
        }
        Text(text, color = color, fontSize = Tokens.uiSize, fontFamily = Tokens.uiFont)
    }
}

private const val TINT_OUTLINE_ALPHA = 0.6f

@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    mono: Boolean = false,
    password: Boolean = false,
    tag: String? = null,
    onSubmit: (() -> Unit)? = null,
) {
    val style = TextStyle(
        color = Tokens.text,
        fontSize = if (mono) Tokens.monoSize else Tokens.uiSize,
        fontFamily = if (mono) Tokens.monoFont else Tokens.uiFont,
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(Tokens.text),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = if (onSubmit != null) ImeAction.Done else ImeAction.Default),
        keyboardActions = KeyboardActions(onDone = { onSubmit?.invoke() }),
        modifier = modifier
            .let { if (tag != null) it.testTag(tag) else it }
            .background(Tokens.bg, corner)
            .border(1.dp, Tokens.line, corner)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = style.copy(color = Tokens.faint))
                inner()
            }
        },
    )
}

@Composable
fun Hint(text: String, color: Color = Tokens.faint) {
    Text(text, color = color, fontSize = Tokens.hintSize, fontFamily = Tokens.uiFont)
}

/** Shows [text] on hover: the full value of something shortened to fit (D44). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = {
            Text(
                text,
                color = Tokens.text,
                fontSize = Tokens.hintSize,
                fontFamily = Tokens.uiFont,
                modifier = Modifier.background(Tokens.panel, corner).border(1.dp, Tokens.line, corner)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        },
        modifier = modifier,
        delayMillis = TOOLTIP_DELAY_MS,
        content = content,
    )
}

private const val TOOLTIP_DELAY_MS = 500
