package app.mqttexplorer.ui.inspect

import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

object Clipboard {
    fun setText(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }
}
