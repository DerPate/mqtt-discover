package app.mqttdiscover.core

/** A [ByteSource] over an array this object owns, such as a formatted copy; the array never escapes. */
class ByteArraySource(private val bytes: ByteArray) : ByteSource {
    override val size: Int get() = bytes.size

    override fun byteAt(index: Int): Byte = bytes[index]

    override fun copyRange(from: Int, to: Int): ByteArray = bytes.copyOfRange(from, to)
}
