package app.mqttdiscover.ui.inspect

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val clockMillis: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

internal fun Instant.clock(zone: ZoneId): String = clockMillis.format(atZone(zone))

internal fun plural(n: Long, one: String, many: String) = if (n == 1L) one else many
