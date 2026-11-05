package app.mqttdiscover.testing

import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8EncryptorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.util.io.pem.PemObject
import java.math.BigInteger
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.outputStream
import kotlin.io.path.writer

enum class KeyFormat { PKCS8, PKCS1_RSA, SEC1_EC, PKCS8_ENCRYPTED }

data class Issued(val cert: X509Certificate, val chain: List<X509Certificate>, val keys: KeyPair)

data class PemFiles(val cert: Path, val key: Path)

/** Throwaway test PKI generated per test run; no key material is committed. */
class TestPki(private val dir: Path, caName: String = "test-root-ca") {
    class Ca(val cert: X509Certificate, val keys: KeyPair)

    private val bc = BouncyCastleProvider()
    private val serial = AtomicLong(System.nanoTime())
    private var counter = 0

    val ca: Ca = newCa(caName)
    val caPem: Path = writeCerts("ca", listOf(ca.cert))

    fun newCa(name: String): Ca {
        val keys = keyPair("RSA")
        val subject = X500Name("CN=$name")
        val builder = JcaX509v3CertificateBuilder(subject, nextSerial(), notBefore(), notAfter(), subject, keys.public)
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        return Ca(sign(builder, keys), keys)
    }

    fun serverCert(san: String, ca: Ca = this.ca): Issued = issue("CN=$san", ca, "RSA") { b ->
        b.addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, san)))
        b.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
    }

    fun clientCert(cn: String, ca: Ca = this.ca, keyAlgorithm: String = "RSA"): Issued = issue("CN=$cn", ca, keyAlgorithm) { b ->
        b.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth))
    }

    fun writePem(issued: Issued, keyFormat: KeyFormat, password: CharArray? = null): PemFiles {
        val n = ++counter
        val cert = writeCerts("cert-$n", issued.chain)
        val key = dir.resolve("key-$n.pem")
        JcaPEMWriter(key.writer()).use { w ->
            when (keyFormat) {
                KeyFormat.PKCS8 -> w.writeObject(PemObject("PRIVATE KEY", issued.keys.private.encoded))

                KeyFormat.PKCS1_RSA -> w.writeObject(issued.keys.private)

                KeyFormat.SEC1_EC -> w.writeObject(PemObject("EC PRIVATE KEY", opensslSec1(issued.keys)))

                KeyFormat.PKCS8_ENCRYPTED -> w.writeObject(
                    JcaPKCS8Generator(
                        issued.keys.private,
                        JceOpenSSLPKCS8EncryptorBuilder(JcaPKCS8Generator.AES_256_CBC).setProvider(bc)
                            .setPassword(requireNotNull(password)).build(),
                    ),
                )
            }
        }
        return PemFiles(cert, key)
    }

    fun writeCombinedPem(issued: Issued): Path {
        val file = dir.resolve("combined-${++counter}.pem")
        JcaPEMWriter(file.writer()).use { w ->
            issued.chain.forEach(w::writeObject)
            w.writeObject(PemObject("PRIVATE KEY", issued.keys.private.encoded))
        }
        return file
    }

    fun writePkcs12(vararg entries: Pair<String, Issued>, password: CharArray): Path {
        val file = dir.resolve("bundle-${++counter}.p12")
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        entries.forEach { (alias, issued) -> ks.setKeyEntry(alias, issued.keys.private, password, issued.chain.toTypedArray()) }
        file.outputStream().use { ks.store(it, password) }
        return file
    }

    fun writeKeyStore(type: String, alias: String, issued: Issued, password: CharArray): Path {
        val file = dir.resolve("$alias-${++counter}.${type.lowercase()}")
        val ks = KeyStore.getInstance(type).apply { load(null, null) }
        ks.setKeyEntry(alias, issued.keys.private, password, issued.chain.toTypedArray())
        file.outputStream().use { ks.store(it, password) }
        return file
    }

    fun writeTrustStore(type: String, vararg cas: Ca, password: CharArray): Path {
        val file = dir.resolve("trust-${++counter}.${type.lowercase()}")
        val ks = KeyStore.getInstance(type).apply { load(null, null) }
        cas.forEachIndexed { i, c -> ks.setCertificateEntry("ca-$i", c.cert) }
        file.outputStream().use { ks.store(it, password) }
        return file
    }

    fun writeCerts(name: String, certs: List<X509Certificate>): Path {
        val file = dir.resolve("$name.pem")
        JcaPEMWriter(file.writer()).use { w -> certs.forEach(w::writeObject) }
        return file
    }

    /** SEC1 as OpenSSL writes it: curve OID and public key embedded. */
    private fun opensslSec1(keys: KeyPair): ByteArray {
        val info = PrivateKeyInfo.getInstance(keys.private.encoded)
        val d = org.bouncycastle.asn1.sec.ECPrivateKey.getInstance(info.parsePrivateKey()).key
        val pub = SubjectPublicKeyInfo.getInstance(keys.public.encoded).publicKeyData
        return org.bouncycastle.asn1.sec.ECPrivateKey(256, d, pub, info.privateKeyAlgorithm.parameters).encoded
    }

    private fun issue(subject: String, ca: Ca, keyAlgorithm: String, extend: (JcaX509v3CertificateBuilder) -> Unit): Issued {
        val keys = keyPair(keyAlgorithm)
        val builder = JcaX509v3CertificateBuilder(
            X500Name(ca.cert.subjectX500Principal.name),
            nextSerial(),
            notBefore(),
            notAfter(),
            X500Name(subject),
            keys.public,
        )
        extend(builder)
        val cert = sign(builder, ca.keys)
        return Issued(cert, listOf(cert, ca.cert), keys)
    }

    private fun sign(builder: JcaX509v3CertificateBuilder, issuerKeys: KeyPair): X509Certificate {
        val alg = if (issuerKeys.private.algorithm == "EC") "SHA256withECDSA" else "SHA256withRSA"
        val holder = builder.build(JcaContentSignerBuilder(alg).setProvider(bc).build(issuerKeys.private))
        return JcaX509CertificateConverter().setProvider(bc).getCertificate(holder)
    }

    private fun keyPair(algorithm: String): KeyPair = KeyPairGenerator.getInstance(algorithm).run {
        if (algorithm == "EC") initialize(ECGenParameterSpec("secp256r1")) else initialize(2048)
        generateKeyPair()
    }

    private fun nextSerial() = BigInteger.valueOf(serial.incrementAndGet())
    private fun notBefore() = Date.from(Instant.now().minus(1, ChronoUnit.DAYS))
    private fun notAfter() = Date.from(Instant.now().plus(365, ChronoUnit.DAYS))
}
