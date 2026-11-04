package app.mqttdiscover.core

import java.util.Locale

/** Thousands separators as in the agreed copy ("65,535"), independent of the OS locale. */
fun Long.grouped(): String = String.format(Locale.US, "%,d", this)

fun Int.grouped(): String = toLong().grouped()
