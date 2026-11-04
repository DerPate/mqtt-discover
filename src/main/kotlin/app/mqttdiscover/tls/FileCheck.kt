package app.mqttdiscover.tls

enum class FileKind { CA_CERTIFICATE, CERTIFICATE_CHAIN, PRIVATE_KEY, PKCS12 }

sealed interface FileCheck {
    data class Ok(val summary: String) : FileCheck
    data class Problem(val message: String) : FileCheck
}
