package app.mqttdiscover.tls

import app.mqttdiscover.profiles.IdentityReference
import app.mqttdiscover.profiles.SecurityMode
import app.mqttdiscover.profiles.TrustConfig
import app.mqttdiscover.profiles.sampleProfile
import app.mqttdiscover.testing.KeyFormat
import app.mqttdiscover.testing.TestPki
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.nio.file.Path
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TlsMaterialLoaderTest {
    @TempDir
    lateinit var dir: Path
    private val pki by lazy { TestPki(dir) }
    private val loader = TlsMaterialLoader()

    private fun TlsMaterial.km() = keyManagerFactory!!.keyManagers.single() as X509KeyManager
    private fun TlsMaterial.onlyAlias(keyType: String = "RSA") = km().getClientAliases(keyType, null).single()
    private fun failure(block: () -> Unit) = assertFailsWith<TlsException> { block() }.error

    @Test
    fun `no security loads nothing and touches no file`() {
        val gone = dir.resolve("gone.pem")
        val p = sampleProfile(identity = IdentityReference.PemFiles(gone, gone))
            .copy(security = SecurityMode.NONE, trust = TrustConfig.CaFile(gone))
        assertNull(loader.load(p, null))
    }

    @Test
    fun `tls loads trust without a client identity`() {
        val m = loader.load(sampleProfile().copy(security = SecurityMode.TLS, trust = TrustConfig.CaFile(pki.caPem), identity = null), null)
        assertNotNull(m)
        assertNull(m.keyManagerFactory)
        assertNotNull(m.trustManagerFactory)
    }

    @Test
    fun `tls ignores an identity left in the profile`() {
        val gone = dir.resolve("gone.pfx")
        val p = sampleProfile(identity = IdentityReference.Pkcs12(gone, null))
            .copy(security = SecurityMode.TLS, trust = TrustConfig.SystemStore)
        val m = loader.load(p, null)
        assertNotNull(m)
        assertNull(m.keyManagerFactory)
    }

    @Test
    fun `mtls loads trust and identity from the profile`() {
        val files = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val p = sampleProfile(identity = IdentityReference.PemFiles(files.cert, files.key)).copy(trust = TrustConfig.CaFile(pki.caPem))
        val m = loader.load(p, null)
        assertNotNull(m)
        assertNotNull(m.km().getPrivateKey(m.onlyAlias()))
    }

    @ParameterizedTest
    @EnumSource(KeyFormat::class)
    fun `loads PEM identities in every supported key format`(fmt: KeyFormat) {
        val keyType = if (fmt == KeyFormat.SEC1_EC) "EC" else "RSA"
        val pw = if (fmt == KeyFormat.PKCS8_ENCRYPTED) "pw".toCharArray() else null
        val files = pki.writePem(pki.clientCert("explorer", keyAlgorithm = keyType), fmt, pw)
        val m = loader.load(TrustConfig.CaFile(pki.caPem), IdentityReference.PemFiles(files.cert, files.key), pw)
        val alias = m.onlyAlias(keyType)
        assertNotNull(m.km().getPrivateKey(alias))
        assertEquals(2, m.km().getCertificateChain(alias).size)
        assertEquals(
            "CN=test-root-ca",
            (m.trustManagerFactory!!.trustManagers.single() as X509TrustManager).acceptedIssuers.single().subjectX500Principal.name,
        )
    }

    @Test
    fun `combined PEM, BOM and CRLF are accepted`() {
        val combined = pki.writeCombinedPem(pki.clientCert("explorer"))
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val crlfBom = dir.resolve("bom.pem").apply { writeBytes(bom + combined.readText().replace("\n", "\r\n").toByteArray()) }
        val m = loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(crlfBom, crlfBom), null)
        assertNull(m.trustManagerFactory)
        assertNotNull(m.km().getPrivateKey(m.onlyAlias()))
    }

    @Test
    fun `pkcs12 alias selection and errors`() {
        val pw = "s3cret".toCharArray()
        val two = pki.writePkcs12("explorer" to pki.clientCert("explorer"), "ops-legacy" to pki.clientCert("ops"), password = pw)
        assertEquals(listOf("explorer", "ops-legacy"), loader.listAliases(two, pw).sorted())
        assertIs<TlsError.MultipleIdentities>(failure { loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, null), pw) })
        assertIs<TlsError.WrongPassword>(
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "explorer"), "nope".toCharArray())
            },
        )
        assertIs<TlsError.AliasNotFound>(failure { loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "x"), pw) })
        assertIs<TlsError.PasswordRequired>(
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "explorer"), null)
            },
        )
        val m = loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "ops-legacy"), pw)
        assertEquals("CN=ops", m.km().getCertificateChain(m.onlyAlias()).first().subjectX500Principal.name)
    }

    @Test
    fun `single-identity pkcs12 needs no alias`() {
        val pw = "pw".toCharArray()
        val one = pki.writePkcs12("only" to pki.clientCert("solo"), password = pw)
        val m = loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(one, null), pw)
        assertEquals("CN=solo", m.km().getCertificateChain(m.onlyAlias()).first().subjectX500Principal.name)
    }

    @Test
    fun `mismatched key, missing file, encrypted key without password`() {
        val a = pki.writePem(pki.clientCert("a"), KeyFormat.PKCS8)
        val b = pki.writePem(pki.clientCert("b"), KeyFormat.PKCS8)
        assertEquals(
            TlsError.KeyDoesNotMatchCertificate,
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(a.cert, b.key), null)
            },
        )
        val missing = dir.resolve("missing.pem")
        assertEquals(
            TlsError.FileMissing(missing),
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(missing, a.key), null)
            },
        )
        val enc = pki.writePem(pki.clientCert("c"), KeyFormat.PKCS8_ENCRYPTED, "pw".toCharArray())
        assertEquals(
            TlsError.PasswordRequired(enc.key),
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(enc.cert, enc.key), null)
            },
        )
        assertEquals(
            TlsError.WrongPassword(enc.key),
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(enc.cert, enc.key), "x".toCharArray())
            },
        )
        assertEquals(
            TlsError.NoPrivateKey(a.cert),
            failure {
                loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(a.cert, a.cert), null)
            },
        )
    }

    @Test
    fun `file check summaries`() {
        val files = pki.writePem(pki.clientCert("mqtt-discover"), KeyFormat.PKCS8)
        val chain = loader.inspect(files.cert, FileKind.CERTIFICATE_CHAIN)
        assertTrue(
            (chain as FileCheck.Ok).summary.matches(
                Regex("✓ Certificate chain with 2 certificates · CN=mqtt-discover · valid until \\d{4}-\\d{2}-\\d{2}"),
            ),
            chain.summary,
        )
        val ca = loader.inspect(pki.caPem, FileKind.CA_CERTIFICATE) as FileCheck.Ok
        assertTrue(ca.summary.matches(Regex("✓ X.509 CA certificate · test-root-ca · valid until \\d{4}-\\d{2}-\\d{2}")), ca.summary)
        assertEquals(FileCheck.Ok("✓ Private key, PKCS#8, unencrypted · RSA 2048"), loader.inspect(files.key, FileKind.PRIVATE_KEY))
        val ec = pki.writePem(pki.clientCert("e", keyAlgorithm = "EC"), KeyFormat.SEC1_EC)
        assertEquals(FileCheck.Ok("✓ Private key, SEC1, unencrypted · EC P-256"), loader.inspect(ec.key, FileKind.PRIVATE_KEY))
        val rsa1 = pki.writePem(pki.clientCert("r"), KeyFormat.PKCS1_RSA)
        assertEquals(FileCheck.Ok("✓ Private key, PKCS#1, unencrypted · RSA 2048"), loader.inspect(rsa1.key, FileKind.PRIVATE_KEY))
        val enc = pki.writePem(pki.clientCert("c"), KeyFormat.PKCS8_ENCRYPTED, "pw".toCharArray())
        assertEquals(
            FileCheck.Ok("✓ Private key, PKCS#8, encrypted · password is asked when connecting"),
            loader.inspect(enc.key, FileKind.PRIVATE_KEY),
        )
        val p12 = pki.writePkcs12("x" to pki.clientCert("x"), password = "pw".toCharArray())
        assertEquals(FileCheck.Ok("✓ PKCS#12 bundle · password is asked when connecting"), loader.inspect(p12, FileKind.PKCS12))
        assertEquals(FileCheck.Problem("This isn’t a PKCS#12 / PFX bundle."), loader.inspect(files.cert, FileKind.PKCS12))
        assertEquals(FileCheck.Problem("No private key found in this file."), loader.inspect(files.cert, FileKind.PRIVATE_KEY))
        assertEquals(
            FileCheck.Problem("File not found. Check the path or choose the file again."),
            loader.inspect(dir.resolve("missing.pem"), FileKind.PRIVATE_KEY),
        )
    }

    @Test
    fun `corrupt PEM is reported as unreadable`() {
        val a = pki.writePem(pki.clientCert("a"), KeyFormat.PKCS8)
        val corrupt = dir.resolve("corrupt.key").apply {
            toFile().writeText("-----BEGIN PRIVATE KEY-----\n!!!not base64!!!\n-----END PRIVATE KEY-----\n")
        }
        assertIs<TlsError.Unreadable>(failure { loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(a.cert, corrupt), null) })
    }

    @Test
    fun `non-ascii path with spaces loads`() {
        val sub = dir.resolve("Jürgen Ö/certs").toFile().apply { mkdirs() }.toPath()
        val files = pki.writePem(pki.clientCert("explorer"), KeyFormat.PKCS8)
        val cert = java.nio.file.Files.copy(files.cert, sub.resolve("client one.crt"))
        val key = java.nio.file.Files.copy(files.key, sub.resolve("client one.key"))
        assertNotNull(loader.load(TrustConfig.SystemStore, IdentityReference.PemFiles(cert, key), null).km())
    }
}
