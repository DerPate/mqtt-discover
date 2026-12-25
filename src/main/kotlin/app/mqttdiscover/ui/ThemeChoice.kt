package app.mqttdiscover.ui

import app.mqttdiscover.profiles.SavedSettings
import app.mqttdiscover.ui.theme.Theme
import app.mqttdiscover.ui.theme.Tokens

/** Applies [theme] to the whole app and keeps it for the next start (D48); without a writable file it lasts for the session. */
fun SavedSettings.chooseTheme(theme: Theme) {
    Tokens.theme = theme
    setTheme(theme.id)
}
