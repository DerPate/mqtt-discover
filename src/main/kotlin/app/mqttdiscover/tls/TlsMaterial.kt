package app.mqttdiscover.tls

import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory

/** [keyManagerFactory] `null` means no client certificate (TLS without mTLS); [trustManagerFactory] `null` means the JDK/OS default trust store. */
data class TlsMaterial(val keyManagerFactory: KeyManagerFactory?, val trustManagerFactory: TrustManagerFactory?)
