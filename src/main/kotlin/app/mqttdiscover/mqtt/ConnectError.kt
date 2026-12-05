package app.mqttdiscover.mqtt

import app.mqttdiscover.tls.TlsError
import com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3ConnAckException
import com.hivemq.client.mqtt.mqtt3.message.connect.connack.Mqtt3ConnAckReturnCode
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5ConnAckException
import com.hivemq.client.mqtt.mqtt5.message.connect.connack.Mqtt5ConnAckReasonCode
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

sealed interface ConnectError {
    val message: String

    data object UntrustedServer : ConnectError {
        override val message get() = "The broker’s certificate isn’t trusted. Check the CA certificate in the profile."
    }
    data class HostnameMismatch(val host: String) : ConnectError {
        override val message get() = "The broker’s certificate doesn’t match $host. Check the broker host in the profile."
    }
    data object ClientCertificateRejected : ConnectError {
        override val message get() = "The broker rejected the client certificate. Check the certificate and that the broker trusts its CA."
    }
    data class Refused(val reason: String, val credentialsRejected: Boolean = false) : ConnectError {
        override val message get() = "The broker refused the connection: $reason."
    }
    data class Unreachable(val host: String, val port: Int) : ConnectError {
        override val message get() = "Can’t reach $host:$port. Check the host, port and network."
    }
    data class WebSocketRejected(val host: String, val port: Int, val status: String) : ConnectError {
        override val message get() =
            "The server at $host:$port answered HTTP $status instead of opening a WebSocket. Check the port and path."
    }
    data object Timeout : ConnectError {
        override val message get() = "The broker didn’t answer within the configured connection timeout."
    }
    data class Tls(val error: TlsError) : ConnectError {
        override val message get() = error.message
    }

    /** Another workspace of this app holds the same broker endpoint and client ID (D34). */
    data class ClientIdInUse(override val message: String) : ConnectError

    data class Other(val reason: String) : ConnectError {
        override val message get() = "Connection failed: $reason."
    }

    companion object {
        // Netty is only a runtime dependency of the HiveMQ client, so its handshake exception is matched by name.
        private val HANDSHAKE_STATUS = Regex("""getStatus: (\d{3}.*)$""")

        fun from(t: Throwable, host: String, port: Int): ConnectError {
            val chain = generateSequence(t) { it.cause }.take(16).toList()
            chain.firstNotNullOfOrNull { it as? Mqtt5ConnAckException }?.let {
                val code = it.mqttMessage.reasonCode
                val credentials = code == Mqtt5ConnAckReasonCode.BAD_USER_NAME_OR_PASSWORD || code == Mqtt5ConnAckReasonCode.NOT_AUTHORIZED
                return Refused(ReasonText.of(code), credentials)
            }
            chain.firstNotNullOfOrNull { it as? Mqtt3ConnAckException }?.let {
                val code = it.mqttMessage.returnCode
                val credentials = code == Mqtt3ConnAckReturnCode.BAD_USER_NAME_OR_PASSWORD || code == Mqtt3ConnAckReturnCode.NOT_AUTHORIZED
                return Refused(ReasonText.of(code.name, code.code), credentials)
            }
            chain.firstOrNull { it.javaClass.simpleName == "WebSocketClientHandshakeException" }?.let {
                val status = HANDSHAKE_STATUS.find(it.message.orEmpty())?.groupValues?.get(1)
                if (status != null) return WebSocketRejected(host, port, status)
            }
            if (chain.any {
                    it is CertPathValidatorException || it.javaClass.simpleName == "SunCertPathBuilderException"
                }
            ) {
                return UntrustedServer
            }
            if (chain.any {
                    it is CertificateException && (it.message ?: "").contains("match", ignoreCase = true)
                }
            ) {
                return HostnameMismatch(host)
            }
            if (chain.any {
                    it is SSLException && (it.message ?: "").contains("alert", ignoreCase = true)
                }
            ) {
                return ClientCertificateRejected
            }
            if (chain.any {
                    it is ConnectException || it is UnknownHostException || it is NoRouteToHostException
                }
            ) {
                return Unreachable(host, port)
            }
            if (chain.any { it is TimeoutException || it.javaClass.simpleName.contains("Timeout") }) return Timeout
            return Other(chain.last().message ?: chain.last().javaClass.simpleName)
        }
    }
}
