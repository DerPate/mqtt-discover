package app.mqttdiscover.tls

import app.mqttdiscover.profiles.EnvironmentProfile
import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.TrustConfig
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.PEMEncryptedKeyPair
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JceOpenSSLPKCS8DecryptorProviderBuilder
import org.bouncycastle.openssl.jcajce.JcePEMDecryptorProviderBuilder
import org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.cert.X509Certificate
import java.security.interfaces.ECKey
import java.security.interfaces.RSAKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.io.path.exists
import kotlin.io.path.readBytes

/** Loads mTLS identities and trust anchors from PEM files or PKCS#12 bundles (spec §7, decision D3). */
class TlsMaterialLoader {
    private val bc = BouncyCastleProvider()
    private val keyConverter = JcaPEMKeyConverter().setProvider(bc)
    private val certConverter = JcaX509CertificateConverter().setProvider(bc)

    fun inspect(path: Path, kind: FileKind): FileCheck {
        if (!path.exists()) return FileCheck.Problem("File not found. Check the path or choose the file again.")
        return try {
            when (kind) {
                FileKind.CA_CERTIFICATE -> certificates(path).firstOrNull()
                    ?.let { FileCheck.Ok("✓ X.509 CA certificate · ${commonName(it)} · valid until ${date(it)}") }
                    ?: FileCheck.Problem("No certificate found in this file.")

                FileKind.CERTIFICATE_CHAIN -> certificates(path).takeIf { it.isNotEmpty() }?.let { chain ->
                    val count = if (chain.size == 1) "1 certificate" else "${chain.size} certificates"
                    FileCheck.Ok("✓ Certificate chain with $count · CN=${commonName(chain.first())} · valid until ${date(chain.first())}")
                } ?: FileCheck.Problem("No certificate found in this file.")

                FileKind.PRIVATE_KEY -> describeKey(path)

                FileKind.PKCS12 -> if (isPkcs12(path)) {
                    FileCheck.Ok("✓ PKCS#12 bundle · password is asked when connecting")
                } else {
                    FileCheck.Problem("This isn’t a PKCS#12 / PFX bundle.")
                }
            }
        } catch (e: Exception) {
            FileCheck.Problem("This file can’t be read: ${e.message ?: e.javaClass.simpleName}.")
        }
    }

    fun listAliases(bundle: Path, password: CharArray): List<String> {
        val ks = openPkcs12(bundle, password)
        return ks.aliases().toList().filter(ks::isKeyEntry)
    }

    /** `null` for a profile without security; trust only for TLS; trust and client identity for mTLS. */
    fun load(profile: EnvironmentProfile, secret: CharArray?): TlsMaterial? = when (profile.security) {
        SecurityMode.NONE -> null
        SecurityMode.TLS -> load(requireNotNull(profile.trust), null, null)
        SecurityMode.MTLS -> load(requireNotNull(profile.trust), requireNotNull(profile.identity), secret)
    }

    fun load(trust: TrustConfig, identity: IdentityReference?, secret: CharArray?): TlsMaterial {
        if (identity == null) return TlsMaterial(null, trustManagers(trust))
        val (key, chain) = when (identity) {
            is IdentityReference.PemFiles -> loadPem(identity, secret)
            is IdentityReference.Pkcs12 -> loadPkcs12(identity, secret)
        }
        val keyPath = when (identity) {
            is IdentityReference.PemFiles -> identity.privateKey
            is IdentityReference.Pkcs12 -> identity.bundle
        }
        if (!keyMatches(key, chain.first(), keyPath)) throw TlsException(TlsError.KeyDoesNotMatchCertificate)
        val memoryPassword = CharArray(0)
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("identity", key, memoryPassword, chain.toTypedArray())
        }
        // SunX509 reports plain aliases, which keeps the chosen identity unambiguous.
        val kmf = KeyManagerFactory.getInstance("SunX509").apply { init(ks, memoryPassword) }
        return TlsMaterial(kmf, trustManagers(trust))
    }

    private fun trustManagers(trust: TrustConfig): TrustManagerFactory? = when (trust) {
        TrustConfig.SystemStore -> null

        is TrustConfig.CaFile -> {
            val certs = certificates(requireFile(trust.path))
            if (certs.isEmpty()) throw TlsException(TlsError.Unreadable(trust.path, "no certificate found"))
            val ks = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                certs.forEachIndexed { i, c -> setCertificateEntry("ca-$i", c) }
            }
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
        }
    }

    private fun loadPem(id: IdentityReference.PemFiles, secret: CharArray?): Pair<PrivateKey, List<X509Certificate>> {
        val chain = certificates(requireFile(id.certificateChain))
        if (chain.isEmpty()) throw TlsException(TlsError.Unreadable(id.certificateChain, "no certificate found"))
        val keyPath = requireFile(id.privateKey)
        val keyObject = pemObjects(keyPath).firstOrNull(::isKeyObject) ?: throw TlsException(TlsError.NoPrivateKey(keyPath))
        val key = when (keyObject) {
            is PrivateKeyInfo -> keyConverter.getPrivateKey(keyObject)

            // SEC1 keys may omit the embedded public key, so only the private part is converted.
            is PEMKeyPair -> keyConverter.getPrivateKey(keyObject.privateKeyInfo)

            is PKCS8EncryptedPrivateKeyInfo -> {
                val pw = secret ?: throw TlsException(TlsError.PasswordRequired(keyPath))
                val info = try {
                    keyObject.decryptPrivateKeyInfo(JceOpenSSLPKCS8DecryptorProviderBuilder().setProvider(bc).build(pw))
                } catch (e: Exception) {
                    throw TlsException(TlsError.WrongPassword(keyPath))
                }
                keyConverter.getPrivateKey(info)
            }

            is PEMEncryptedKeyPair -> {
                val pw = secret ?: throw TlsException(TlsError.PasswordRequired(keyPath))
                val pair = try {
                    keyObject.decryptKeyPair(JcePEMDecryptorProviderBuilder().setProvider(bc).build(pw))
                } catch (e: Exception) {
                    throw TlsException(TlsError.WrongPassword(keyPath))
                }
                keyConverter.getPrivateKey(pair.privateKeyInfo)
            }

            else -> throw TlsException(TlsError.NoPrivateKey(keyPath))
        }
        return toJdkKey(key) to chain
    }

    private fun loadPkcs12(id: IdentityReference.Pkcs12, secret: CharArray?): Pair<PrivateKey, List<X509Certificate>> {
        val path = requireFile(id.bundle)
        val pw = secret ?: throw TlsException(TlsError.PasswordRequired(path))
        val ks = openPkcs12(path, pw)
        val aliases = ks.aliases().toList().filter(ks::isKeyEntry)
        val alias = when {
            id.alias != null -> id.alias.takeIf { it in aliases } ?: throw TlsException(TlsError.AliasNotFound(id.alias, aliases))
            aliases.size == 1 -> aliases.single()
            aliases.isEmpty() -> throw TlsException(TlsError.NoPrivateKey(path))
            else -> throw TlsException(TlsError.MultipleIdentities(aliases))
        }
        val key = try {
            ks.getKey(alias, pw) as PrivateKey
        } catch (e: UnrecoverableKeyException) {
            throw TlsException(TlsError.WrongPassword(path))
        }
        return key to ks.getCertificateChain(alias).map { it as X509Certificate }
    }

    private fun openPkcs12(path: Path, password: CharArray): KeyStore {
        val bytes = requireFile(path).readBytes()
        return try {
            KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(bytes), password) }
        } catch (e: IOException) {
            if (e.cause is UnrecoverableKeyException || e.message?.contains("password", ignoreCase = true) == true) {
                throw TlsException(TlsError.WrongPassword(path))
            }
            throw TlsException(TlsError.Unreadable(path, "not a PKCS#12 / PFX bundle"))
        }
    }

    private fun describeKey(path: Path): FileCheck {
        val obj = pemObjects(path).firstOrNull(::isKeyObject) ?: return FileCheck.Problem("No private key found in this file.")
        return when (obj) {
            is PKCS8EncryptedPrivateKeyInfo -> FileCheck.Ok("✓ Private key, PKCS#8, encrypted · password is asked when connecting")

            is PEMEncryptedKeyPair -> FileCheck.Ok("✓ Private key, legacy PEM, encrypted · password is asked when connecting")

            is PrivateKeyInfo -> FileCheck.Ok("✓ Private key, PKCS#8, unencrypted · ${algorithm(keyConverter.getPrivateKey(obj))}")

            is PEMKeyPair -> {
                val key = keyConverter.getPrivateKey(obj.privateKeyInfo)
                val format = if (key.algorithm == "RSA") "PKCS#1" else "SEC1"
                FileCheck.Ok("✓ Private key, $format, unencrypted · ${algorithm(key)}")
            }

            else -> FileCheck.Problem("No private key found in this file.")
        }
    }

    private fun algorithm(key: PrivateKey): String = when (key) {
        is RSAKey -> "RSA ${key.modulus.bitLength()}"
        is ECKey -> "EC P-${key.params.curve.field.fieldSize}"
        else -> key.algorithm
    }

    /** BouncyCastle names EC keys "ECDSA"; JSSE and SunEC only accept JDK "EC"/"RSA" key objects. */
    private fun toJdkKey(key: PrivateKey): PrivateKey {
        val alg = when (key.algorithm) {
            "ECDSA", "EC" -> "EC"
            else -> key.algorithm
        }
        return KeyFactory.getInstance(alg).generatePrivate(PKCS8EncodedKeySpec(key.encoded))
    }

    private fun isPkcs12(path: Path): Boolean = try {
        Pfx.getInstance(ASN1Primitive.fromByteArray(path.readBytes()))
        true
    } catch (e: Exception) {
        false
    }

    private fun keyMatches(key: PrivateKey, cert: X509Certificate, keyPath: Path): Boolean {
        val alg = when (key.algorithm) {
            "RSA" -> "SHA256withRSA"
            "EC" -> "SHA256withECDSA"
            "Ed25519", "Ed448", "EdDSA" -> key.algorithm
            else -> throw TlsException(TlsError.Unreadable(keyPath, "${key.algorithm} keys are not supported"))
        }
        val probe = "mqtt-discover key check".toByteArray()
        val sig = Signature.getInstance(alg).apply {
            initSign(key)
            update(probe)
        }.sign()
        return Signature.getInstance(alg).apply {
            initVerify(cert.publicKey)
            update(probe)
        }.verify(sig)
    }

    private fun certificates(path: Path): List<X509Certificate> =
        pemObjects(path).filterIsInstance<X509CertificateHolder>().map(certConverter::getCertificate)

    private fun pemObjects(path: Path): List<Any> {
        var bytes = path.readBytes()
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            bytes = bytes.copyOfRange(3, bytes.size)
        }
        return try {
            PEMParser(bytes.inputStream().reader(Charsets.US_ASCII)).use { parser ->
                generateSequence { parser.readObject() }.toList()
            }
        } catch (e: IOException) {
            throw TlsException(TlsError.Unreadable(path, e.message ?: "malformed PEM data"))
        }
    }

    private fun isKeyObject(o: Any) =
        o is PrivateKeyInfo || o is PEMKeyPair || o is PKCS8EncryptedPrivateKeyInfo || o is PEMEncryptedKeyPair

    private fun requireFile(path: Path): Path = if (path.exists()) path else throw TlsException(TlsError.FileMissing(path))

    private fun commonName(c: X509Certificate): String =
        c.subjectX500Principal.name.split(',').map(String::trim).firstOrNull { it.startsWith("CN=") }?.removePrefix("CN=")
            ?: c.subjectX500Principal.name

    private fun date(c: X509Certificate): String = DateTimeFormatter.ISO_LOCAL_DATE.format(c.notAfter.toInstant().atZone(ZoneOffset.UTC))
}
