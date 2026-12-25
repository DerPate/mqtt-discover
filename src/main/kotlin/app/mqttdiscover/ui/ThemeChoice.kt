package app.mqttdiscover.ui

import app.mqttdiscover.profiles.SettingsStore
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens
import org.jboss.logging.Logger
import java.io.IOException

/** Applies [theme] to the whole app and keeps it for the next start (D48); without a writable file it lasts for the session. */
fun AppDocument.chooseTheme(theme: Theme, store: SettingsStore) {
    Tokens.theme = theme
    doc = doc.copy(theme = theme.id)
    if (!writable) return
    try {
        store.save(doc)
    } catch (e: IOException) {
        LOG.warnf("The theme could not be saved: %s", e.message)
    }
}

private val LOG: Logger = Logger.getLogger("app.mqttdiscover.ui.ThemeChoice")
