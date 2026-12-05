package app.mqttdiscover.testing

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Test-only TCP relay to a broker. [breakConnections] resets every relayed connection without an MQTT DISCONNECT,
 * which is how a Will gets published; the app itself has no way to force that (design §3.7).
 */
class TcpProxy(private val targetHost: String, private val targetPort: Int) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val sockets = CopyOnWriteArrayList<Socket>()
    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "tcp-proxy-accept") {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                val upstream = Socket(targetHost, targetPort)
                sockets += client
                sockets += upstream
                pipe(client.getInputStream(), upstream.getOutputStream())
                pipe(upstream.getInputStream(), client.getOutputStream())
            }
        }
    }

    /** Abrupt loss: RST on both sides of every relayed connection. */
    fun breakConnections() {
        for (s in sockets) {
            runCatching {
                s.setSoLinger(true, 0)
                s.close()
            }
        }
        sockets.clear()
    }

    override fun close() {
        server.close()
        breakConnections()
    }

    private fun pipe(input: InputStream, output: OutputStream) = thread(isDaemon = true, name = "tcp-proxy-pipe") {
        try {
            input.copyTo(output)
        } catch (_: IOException) {
            // The other side closed or the proxy broke the connection.
        }
    }
}
