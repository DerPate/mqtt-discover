package app.mqttexplorer.tls

import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory

/** [trustManagerFactory] `null` means the JDK/OS default trust store. */
data class TlsMaterial(val keyManagerFactory: KeyManagerFactory, val trustManagerFactory: TrustManagerFactory?)
