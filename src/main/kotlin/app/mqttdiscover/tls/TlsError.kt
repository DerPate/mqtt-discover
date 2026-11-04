package app.mqttdiscover.tls

import java.nio.file.Path

sealed interface TlsError {
    val message: String

    data class FileMissing(val path: Path) : TlsError {
        override val message get() = "File not found: $path. Check the path or choose the file again."
    }
    data class Unreadable(val path: Path, val reason: String) : TlsError {
        override val message get() = "${path.fileName} can’t be read: $reason."
    }
    data class PasswordRequired(val path: Path) : TlsError {
        override val message get() = "${path.fileName} is password-protected. Enter its password to connect."
    }
    data class WrongPassword(val path: Path) : TlsError {
        override val message get() = "Wrong password. The bundle could not be opened."
    }
    data class NoPrivateKey(val path: Path) : TlsError {
        override val message get() = "No private key found in ${path.fileName}."
    }
    data object KeyDoesNotMatchCertificate : TlsError {
        override val message get() = "The private key doesn’t belong to the certificate."
    }
    data class AliasNotFound(val alias: String, val available: List<String>) : TlsError {
        override val message get() = "$alias isn’t in the bundle. Available: ${available.joinToString(", ")}."
    }
    data class MultipleIdentities(val available: List<String>) : TlsError {
        override val message get() = "The bundle holds several identities. Choose one: ${available.joinToString(", ")}."
    }
}

class TlsException(val error: TlsError) : Exception(error.message)
