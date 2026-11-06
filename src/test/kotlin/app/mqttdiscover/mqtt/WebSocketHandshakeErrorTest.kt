package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MessageRecord
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.profiles.sampleProfile
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class WebSocketHandshakeErrorTest {
    /** Stands in for Netty's exception, which is only on the runtime classpath; matched by simple name. */
    private class WebSocketClientHandshakeException(message: String) : RuntimeException(message)

    @Test
    fun `failed websocket handshake names the http status`() {
        val e = RuntimeException("wrapped", WebSocketClientHandshakeException("Invalid handshake response getStatus: 404 Not Found"))
        val error = ConnectError.from(e, "localhost", 8083)
        assertEquals(ConnectError.WebSocketRejected("localhost", 8083, "404 Not Found"), error)
        assertEquals(
            "The server at localhost:8083 answered HTTP 404 Not Found instead of opening a WebSocket. Check the port and path.",
            error.message,
        )
    }

    @Test
    fun `a 200 answer is also a rejected handshake`() {
        val e = WebSocketClientHandshakeException("Invalid handshake response getStatus: 200 OK")
        assertEquals(ConnectError.WebSocketRejected("h", 1, "200 OK"), ConnectError.from(e, "h", 1))
    }

    @Test
    fun `websocket profile against a plain http server reports the http status`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") {
                it.sendResponseHeaders(404, -1)
                it.close()
            }
            start()
        }
        try {
            val p = sampleProfile().copy(
                host = "127.0.0.1",
                port = server.address.port,
                transport = Transport.WebSocket("/mqtt"),
                security = SecurityMode.NONE,
            )
            val listener = object : ConnectionListener {
                override fun onMessage(record: MessageRecord) = Unit
                override fun onConnectionLost(cause: Throwable?) = Unit
            }
            val r = HiveMqConnectionFactory().create(p, null, Generation(1), null, null, listener).connect()
            assertEquals(ConnectResult.Failed(ConnectError.WebSocketRejected("127.0.0.1", server.address.port, "404 Not Found")), r)
        } finally {
            server.stop(0)
        }
    }
}
