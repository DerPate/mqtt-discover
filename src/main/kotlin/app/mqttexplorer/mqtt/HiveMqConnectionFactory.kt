package app.mqttexplorer.mqtt

import app.mqttexplorer.core.Generation
import app.mqttexplorer.core.MqttVersion
import app.mqttexplorer.profiles.EnvironmentProfile
import app.mqttexplorer.tls.TlsMaterial
import com.hivemq.client.mqtt.MqttClientSslConfig
import com.hivemq.client.mqtt.MqttClientTransportConfig
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class HiveMqConnectionFactory(private val receiveIds: AtomicLong = AtomicLong()) : MqttConnectionFactory {
    override fun create(
        profile: EnvironmentProfile,
        tls: TlsMaterial,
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
        const val TIMEOUT_SECONDS = 10L

        // Host name verification is left to the client's default endpoint identification;
        // HiveMqConnectionIT "wrong host name is reported" pins that behavior.
        fun transport(profile: EnvironmentProfile, tls: TlsMaterial): MqttClientTransportConfig {
            val ssl = MqttClientSslConfig.builder()
                .keyManagerFactory(tls.keyManagerFactory)
                .apply { tls.trustManagerFactory?.let(::trustManagerFactory) }
                .handshakeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            return MqttClientTransportConfig.builder()
                .serverHost(profile.host)
                .serverPort(profile.port)
                .sslConfig(ssl)
                .socketConnectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .mqttConnectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }
    }
}
