package app.mqttdiscover.testing

import com.github.dockerjava.api.model.ExposedPort
import com.github.dockerjava.api.model.PortBinding
import com.github.dockerjava.api.model.Ports
import com.hivemq.client.mqtt.MqttClient
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient
import org.testcontainers.hivemq.HiveMQContainer
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile
import java.net.ServerSocket
import java.nio.file.Files
import java.util.UUID
import kotlin.io.path.writeText

/**
 * HiveMQ CE with a REQUIRED-client-auth TLS listener on 8883, a plain listener on 1883 (also used by test helpers),
 * a TLS listener without client authentication on 8884, a WebSocket listener on 8000 and a TLS WebSocket listener
 * with optional client authentication on 8443 (both at `/mqtt`).
 */
class HiveMqTlsBroker(
    private val pki: TestPki,
    private val serverSan: String = "localhost",
    private val retainAvailable: Boolean = true,
    private val maxQos: Int = 2,
    /** Host ports kept across [restart]; random ports would change when the container restarts. */
    private val fixedPorts: Boolean = false,
) : AutoCloseable {
    private val password = "changeit"
    private val container = HiveMQContainer(DockerImageName.parse(IMAGE)).withExposedPorts(*CONTAINER_PORTS)

    val host: String get() = container.host
    val port: Int get() = container.getMappedPort(8883)
    val plainPort: Int get() = container.getMappedPort(1883)
    val tlsOnlyPort: Int get() = container.getMappedPort(8884)
    val wsPort: Int get() = container.getMappedPort(8000)
    val wssPort: Int get() = container.getMappedPort(8443)

    fun start(): HiveMqTlsBroker {
        val dir = Files.createTempDirectory("hivemq-tls")
        val keystore = pki.writeKeyStore("JKS", "broker", pki.serverCert(serverSan), password.toCharArray())
        val truststore = pki.writeTrustStore("JKS", pki.ca, password = password.toCharArray())
        val config = dir.resolve("config.xml").apply { writeText(config()) }
        if (fixedPorts) {
            val bindings = CONTAINER_PORTS.map {
                PortBinding(Ports.Binding.bindPort(ServerSocket(0).use { s -> s.localPort }), ExposedPort(it))
            }
            container.withCreateContainerCmdModifier { cmd -> cmd.hostConfig!!.withPortBindings(bindings) }
        }
        container
            .withHiveMQConfig(MountableFile.forHostPath(config))
            .withFileInHomeFolder(MountableFile.forHostPath(keystore, 0b110_100_100), "/conf/server.jks")
            .withFileInHomeFolder(MountableFile.forHostPath(truststore, 0b110_100_100), "/conf/trust.jks")
            .start()
        return this
    }

    /** Plain MQTT 5 client on the non-TLS listener, for publishing fixtures. */
    fun helperClient(): Mqtt5BlockingClient = MqttClient.builder().useMqttVersion5()
        .identifier("helper-" + UUID.randomUUID()).serverHost(host).serverPort(plainPort)
        .buildBlocking().also { it.connect() }

    fun stop() = container.stop()

    fun pause() = container.dockerClient.pauseContainerCmd(container.containerId).exec()

    fun unpause() = container.dockerClient.unpauseContainerCmd(container.containerId).exec()

    /** Docker restart: open connections drop and ports stay with [fixedPorts]; retained messages do not survive (in-memory). */
    fun restart() {
        check(fixedPorts) { "restart needs fixedPorts" }
        container.dockerClient.restartContainerCmd(container.containerId).withTimeout(30).exec()
    }

    /** Kill and start again: unlike [restart], the broker gets no graceful shutdown, so connections drop at once. */
    fun crash() {
        check(fixedPorts) { "crash needs fixedPorts" }
        container.dockerClient.killContainerCmd(container.containerId).exec()
        container.dockerClient.startContainerCmd(container.containerId).exec()
    }

    override fun close() = stop()

    private fun tls(clientAuth: String) = """
        <tls>
          <keystore>
            <path>/opt/hivemq/conf/server.jks</path>
            <password>$password</password>
            <private-key-password>$password</private-key-password>
          </keystore>
          <truststore>
            <path>/opt/hivemq/conf/trust.jks</path>
            <password>$password</password>
          </truststore>
          <client-authentication-mode>$clientAuth</client-authentication-mode>
        </tls>
    """.trimIndent()

    private val webSocket = """
        <path>/mqtt</path>
        <subprotocols><subprotocol>mqttv3.1</subprotocol><subprotocol>mqtt</subprotocol></subprotocols>
        <allow-extensions>true</allow-extensions>
    """.trimIndent()

    private fun config() = """
        <?xml version="1.0"?>
        <hivemq>
          <listeners>
            <tcp-listener><port>1883</port><bind-address>0.0.0.0</bind-address></tcp-listener>
            <tls-tcp-listener><port>8883</port><bind-address>0.0.0.0</bind-address>${tls("REQUIRED")}</tls-tcp-listener>
            <tls-tcp-listener><port>8884</port><bind-address>0.0.0.0</bind-address>${tls("NONE")}</tls-tcp-listener>
            <websocket-listener><port>8000</port><bind-address>0.0.0.0</bind-address>$webSocket</websocket-listener>
            <tls-websocket-listener><port>8443</port><bind-address>0.0.0.0</bind-address>$webSocket${tls(
        "OPTIONAL",
    )}</tls-websocket-listener>
          </listeners>
          <mqtt>
            <retained-messages><enabled>$retainAvailable</enabled></retained-messages>
            <quality-of-service><max-qos>$maxQos</max-qos></quality-of-service>
          </mqtt>
        </hivemq>
    """.trimIndent().trimStart() // interpolated multi-line snippets defeat trimIndent; <?xml must be the first characters

    companion object {
        const val IMAGE = "hivemq/hivemq-ce:2026.5"
        private val CONTAINER_PORTS = arrayOf(1883, 8883, 8884, 8000, 8443)

        fun clientFiles(pki: TestPki, cn: String = "explorer", ca: TestPki.Ca = pki.ca): PemFiles =
            pki.writePem(pki.clientCert(cn, ca), KeyFormat.PKCS8)
    }
}

inline fun <T> Mqtt5BlockingClient.use(block: (Mqtt5BlockingClient) -> T): T = try {
    block(this)
} finally {
    disconnect()
}
