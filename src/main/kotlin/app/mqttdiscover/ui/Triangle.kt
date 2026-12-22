package app.mqttdiscover.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

/** Solid ▶ (collapsed) or ▼ (expanded), drawn as a shape so it stays crisp at any scale. */
@Composable
internal fun Triangle(expanded: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            if (expanded) {
                moveTo(0f, size.height * 0.2f)
                lineTo(size.width, size.height * 0.2f)
                lineTo(size.width / 2, size.height * 0.9f)
            } else {
                moveTo(size.width * 0.2f, 0f)
                lineTo(size.width * 0.9f, size.height / 2)
                lineTo(size.width * 0.2f, size.height)
            }
            close()
        }
        drawPath(path, color)
    }
}
