package app.mqttdiscover.ui

import app.mqttdiscover.publisher.PayloadFileChooser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The native file dialogs, opened on the UI thread. */
object SwingPayloadFileChooser : PayloadFileChooser {
    override suspend fun chooseLoad() = withContext(Dispatchers.Main) { openPayloadFile() }

    override suspend fun chooseSave(suggested: String) = withContext(Dispatchers.Main) { saveFile(suggested, "Save original payload") }
}
