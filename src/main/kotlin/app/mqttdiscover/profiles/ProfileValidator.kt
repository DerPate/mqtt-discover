package app.mqttdiscover.profiles

import app.mqttdiscover.core.TopicNames
import java.nio.file.Path

data class FieldError(val field: String, val message: String)

object ProfileValidator {
    fun validate(all: List<EnvironmentProfile>, p: EnvironmentProfile): List<FieldError> = buildList {
        if (p.name.isBlank()) {
            add(FieldError("name", "Enter a name."))
        } else if (all.any { it.id != p.id && it.name.trim() == p.name.trim() }) {
            add(FieldError("name", "Another profile is already called ${p.name.trim()}."))
        }
        if (p.host.isBlank()) add(FieldError("host", "Enter the broker host."))
        if (p.port !in 1..65535) add(FieldError("port", "Enter a port from 1 to 65535."))
        if (p.clientId.isBlank()) add(FieldError("clientId", "Enter a client ID."))
        val trust = p.trust
        if (trust is TrustConfig.CaFile && trust.path.isUnset()) {
            add(FieldError("trust", "Choose a CA certificate or use the operating system trust store."))
        }
        when (val id = p.identity) {
            is IdentityReference.PemFiles -> if (id.certificateChain.isUnset() || id.privateKey.isUnset()) {
                add(FieldError("identity", "Choose a certificate and a private key."))
            }

            is IdentityReference.Pkcs12 -> if (id.bundle.isUnset()) add(FieldError("identity", "Choose a PKCS#12 / PFX bundle."))

            null -> Unit
        }
        val seen = mutableSetOf<String>()
        for (s in p.subscriptions) {
            val problem = TopicNames.validateFilter(s.filter)
            when {
                problem != null -> add(FieldError("subscriptions", problem))
                !seen.add(s.filter) -> add(FieldError("subscriptions", "${s.filter} is listed twice."))
            }
        }
    }

    private fun Path.isUnset() = toString().isBlank()
}
