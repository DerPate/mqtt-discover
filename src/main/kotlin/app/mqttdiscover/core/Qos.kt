package app.mqttdiscover.core

enum class Qos(val code: Int) {
    AT_MOST_ONCE(0),
    AT_LEAST_ONCE(1),
    EXACTLY_ONCE(2),
    ;

    companion object {
        fun of(code: Int): Qos = entries.first { it.code == code }
    }
}
