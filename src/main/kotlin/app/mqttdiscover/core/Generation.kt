package app.mqttdiscover.core

/** Connection generation; incremented on every profile switch so late callbacks can be discarded. */
@JvmInline
value class Generation(val value: Long) {
    fun next(): Generation = Generation(value + 1)
}
