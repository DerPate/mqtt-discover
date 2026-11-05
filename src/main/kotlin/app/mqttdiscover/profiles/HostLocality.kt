package app.mqttdiscover.profiles

private val LOOPBACK_V4 = Regex("""^127(\.\d{1,3}){3}$""")

/** Loopback by name or literal address; no DNS lookup. */
fun isLocalHost(host: String): Boolean {
    val h = host.trim().removePrefix("[").removeSuffix("]").lowercase()
    return h == "localhost" || h == "::1" || LOOPBACK_V4.matches(h)
}
