package app.mqttexplorer.mqtt

import app.mqttexplorer.tls.TlsError
import com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3ConnAckException
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5ConnAckException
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
    data class Refused(val reason: String) : ConnectError {
        override val message get() = "The broker refused the connection: $reason."
    }
    data class Unreachable(val host: String, val port: Int) : ConnectError {
        override val message get() = "Can’t reach $host:$port. Check the host, port and network."
    }
    data object Timeout : ConnectError {
        override val message get() = "The broker didn’t answer within 10 seconds."
    }
    data class Tls(val error: TlsError) : ConnectError {
        override val message get() = error.message
    }
    data class Other(val reason: String) : ConnectError {
        override val message get() = "Connection failed: $reason."
    }

    companion object {
        fun from(t: Throwable, host: String, port: Int): ConnectError {
            val chain = generateSequence(t) { it.cause }.take(16).toList()
            chain.firstNotNullOfOrNull { it as? Mqtt5ConnAckException }?.let { return Refused(ReasonText.of(it.mqttMessage.reasonCode)) }
            chain.firstNotNullOfOrNull { it as? Mqtt3ConnAckException }?.let { return Refused(ReasonText.of(it.mqttMessage.returnCode.name, it.mqttMessage.returnCode.code)) }
            if (chain.any { it is CertPathValidatorException || it.javaClass.simpleName == "SunCertPathBuilderException" }) return UntrustedServer
            if (chain.any { it is CertificateException && (it.message ?: "").contains("match", ignoreCase = true) }) return HostnameMismatch(host)
            if (chain.any { it is SSLException && (it.message ?: "").contains("alert", ignoreCase = true) }) return ClientCertificateRejected
            if (chain.any { it is ConnectException || it is UnknownHostException || it is NoRouteToHostException }) return Unreachable(host, port)
            if (chain.any { it is TimeoutException || it.javaClass.simpleName.contains("Timeout") }) return Timeout
            return Other(chain.last().message ?: chain.last().javaClass.simpleName)
        }
    }
}
