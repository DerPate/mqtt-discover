package app.mqttexplorer.core

/** Immutable payload bytes shared across history, latest values and drafts; the array never escapes. */
class Payload private constructor(private val bytes: ByteArray) : ByteSource {
    override val size: Int get() = bytes.size

    override fun byteAt(index: Int): Byte = bytes[index]

    override fun copyRange(from: Int, to: Int): ByteArray = bytes.copyOfRange(from, to)

    fun copyBytes(): ByteArray = bytes.copyOf()

    override fun equals(other: Any?): Boolean = other is Payload && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "Payload(${bytes.size} bytes)"

    companion object {
        val EMPTY = Payload(ByteArray(0))

        /** The caller must not modify [bytes] afterwards. */
        fun takeOwnership(bytes: ByteArray): Payload = if (bytes.isEmpty()) EMPTY else Payload(bytes)

        fun utf8(text: String): Payload = takeOwnership(text.encodeToByteArray())
    }
}
