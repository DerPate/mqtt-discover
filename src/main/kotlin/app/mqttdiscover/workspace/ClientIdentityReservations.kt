package app.mqttdiscover.workspace

import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@ConsistentCopyVisibility
data class BrokerClientKey private constructor(val host: String, val port: Int, val clientId: String) {
    companion object {
        fun of(host: String, port: Int, clientId: String): BrokerClientKey {
            val name = host.trim().removeSurrounding("[", "]")
            val canonical = try {
                InetAddress.ofLiteral(name).hostAddress
            } catch (_: IllegalArgumentException) {
                name.removeSuffix(".").lowercase(Locale.ROOT)
            }
            return BrokerClientKey(canonical, port, clientId)
        }
    }
}

class IdentityLease internal constructor(val owner: WorkspaceId, private val release: () -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean()

    override fun close() {
        if (closed.compareAndSet(false, true)) release()
    }
}

/** Callers keep a lease until the old connection and its replacement attempt have stopped using the identity. */
class ClientIdentityReservations {
    private data class Entry(val owner: WorkspaceId, var count: Int)

    private val entries = HashMap<BrokerClientKey, Entry>()

    @Synchronized
    fun tryAcquire(workspaceId: WorkspaceId, key: BrokerClientKey): IdentityLease? {
        val entry = entries.getOrPut(key) { Entry(workspaceId, 0) }
        if (entry.owner != workspaceId) return null
        entry.count++
        return IdentityLease(workspaceId) { release(key, entry) }
    }

    @Synchronized
    fun owner(key: BrokerClientKey): WorkspaceId? = entries[key]?.owner

    @Synchronized
    private fun release(key: BrokerClientKey, entry: Entry) {
        entry.count--
        if (entry.count == 0) entries.remove(key, entry)
    }
}
