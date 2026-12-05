package app.mqttdiscover.mqtt

import app.mqttdiscover.core.Generation
import app.mqttdiscover.core.MqttVersion
import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.Transport
import app.mqttdiscover.tls.TlsMaterial
import com.hivemq.client.mqtt.MqttClientSslConfig
import com.hivemq.client.mqtt.MqttClientTransportConfig
import com.hivemq.client.mqtt.MqttWebSocketConfig
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class HiveMqConnectionFactory(private val receiveIds: AtomicLong = AtomicLong()) : MqttConnectionFactory {
    override fun create(
        profile: EnvironmentProfile,
        tls: TlsMaterial?,
        generation: Generation,
        username: String?,
        password: CharArray?,
        listener: ConnectionListener,
    ): MqttConnection {
        val transport = transport(profile, tls)
        return when (profile.version) {
            MqttVersion.V5 -> HiveMq5Connection(profile, transport, generation, username, password, listener, receiveIds)
            MqttVersion.V3_1_1 -> HiveMq3Connection(profile, transport, generation, username, password, listener, receiveIds)
        }
    }

    companion object {
        // Host name verification is left to the client's default endpoint identification;
        // HiveMqConnectionIT "wrong host name is reported" pins that behavior.
        fun transport(profile: EnvironmentProfile, tls: TlsMaterial?): MqttClientTransportConfig {
            val timeout = profile.options.connectTimeoutSeconds.toLong()
            val ssl = tls?.let {
                MqttClientSslConfig.builder()
                    .apply { it.keyManagerFactory?.let(::keyManagerFactory) }
                    .apply { it.trustManagerFactory?.let(::trustManagerFactory) }
                    .handshakeTimeout(timeout, TimeUnit.SECONDS)
                    .build()
            }
            val webSocket = (profile.transport as? Transport.WebSocket)?.let {
                MqttWebSocketConfig.builder().serverPath(it.path).handshakeTimeout(timeout, TimeUnit.SECONDS).build()
            }
            return MqttClientTransportConfig.builder()
                .serverHost(profile.host)
                .serverPort(profile.port)
                .sslConfig(ssl)
                .webSocketConfig(webSocket)
                .socketConnectTimeout(timeout, TimeUnit.SECONDS)
                .mqttConnectTimeout(timeout, TimeUnit.SECONDS)
                .build()
        }
    }
}
