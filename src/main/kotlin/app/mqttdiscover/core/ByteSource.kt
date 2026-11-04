package app.mqttdiscover.core

interface ByteSource {
    val size: Int
    fun byteAt(index: Int): Byte
    fun copyRange(from: Int, to: Int): ByteArray
}
