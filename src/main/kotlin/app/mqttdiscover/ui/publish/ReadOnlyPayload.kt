package app.mqttdiscover.ui.publish

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mqttdiscover.core.ByteSource
import app.mqttdiscover.payload.RowWrap
import app.mqttdiscover.publisher.OriginalReason
import app.mqttdiscover.publisher.ReadOnlyPayload
import app.mqttdiscover.runtime.PreviewText
import app.mqttdiscover.ui.inspect.PayloadRows
import app.mqttdiscover.ui.inspect.measureRows
import app.mqttdiscover.ui.theme.Tokens

/** An Original draft payload: never editable, shown with the reason and sent byte-for-byte (spec §5). */
@Composable
fun ReadOnlyPayloadViewer(
    src: ByteSource,
    reason: OriginalReason,
    view: ReadOnlyPayload?,
    editLimitBytes: Int,
    onWrap: (RowWrap) -> Unit = {},
) {
    val banner = when (reason) {
        OriginalReason.ABOVE_EDIT_LIMIT ->
            "${PreviewText.sizeLabel(
                src.size.toLong(),
            )} is above the ${PreviewText.sizeLabel(editLimitBytes.toLong())} edit limit. The original bytes are sent unmodified."

        OriginalReason.NOT_UTF8 -> "This payload isn’t valid UTF-8 text, so it can’t be edited. It is sent unmodified."
    }
    Column(Modifier.fillMaxWidth().border(1.dp, Tokens.line).measureRows(onWrap)) {
        Text(
            banner,
            color = Tokens.warn,
            fontSize = Tokens.uiSize,
            fontFamily = Tokens.uiFont,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
        HorizontalDivider(color = Tokens.line)
        if (view !=
            null
        ) {
            PayloadRows(
                view.src,
                view.index,
                json = false,
                view.gutter,
                key = view.src,
                firstMatch = null,
                query = "",
                modifier = Modifier.height(220.dp),
            )
        }
    }
}
