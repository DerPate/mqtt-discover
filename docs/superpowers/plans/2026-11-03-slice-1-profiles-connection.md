# Slice 1 — Profiles, mTLS, Connection Lifecycle, Subscriptions — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-explorer-master.md`.

**Goal:** A runnable Compose Desktop app that manages environment profiles, connects to HiveMQ over mTLS (PEM or PFX), shows the connection lifecycle, and manages subscriptions.

**Architecture:** A single Gradle project with the package layout from master §4. Profiles are stored as one JSON document. TLS material is loaded with BouncyCastle and the JDK `KeyManagerFactory`/`TrustManagerFactory`. `MqttConnection` hides the HiveMQ MQTT 5 and MQTT 3.1.1 clients. `ConnectionManager` owns the lifecycle and the connection generation. `SubscriptionManager` owns desired versus effective filters. The UI implements the connection bar, the subscription strip, the profile dialog and the password prompt from the mockup. The tree, inspect and status areas stay placeholders until slices 2 and 3.

**Tech Stack:** Kotlin/JVM, Compose Multiplatform Desktop (Material 3), kotlinx-coroutines (+ swing), HiveMQ MQTT Client, BouncyCastle `bcprov`/`bcpkix` (jdk18on), Jackson (`jackson-module-kotlin`), JUnit 5 + kotlin-test, Compose UI test, Testcontainers HiveMQ module.

**Spec:** `mqtt-explorer-design-spec.md` §5 (Environment profiles, Subscription management), §7, §14 (Agreed layout: profile setup, secrets prompt), §15 (Connection lifecycle), §16. Mockup: `mockup/layout-mockup.html` (top bar, subscription strip, `#profdlg`, `#pwdlg`).

## Global Constraints

- One Gradle project, one desktop process; package root `app.mqttexplorer` (master §4).
- Pin every dependency and plugin version in `gradle/libs.versions.toml`. Use the latest stable releases at the time of task 1, verified on Maven Central / the Gradle Plugin Portal. Do not invent version numbers.
- JDK toolchain: 25 if the pinned Kotlin and Compose versions support JVM target 25, otherwise 21. Record the choice in the master decision log.
- Profiles never contain passwords or key material. They contain only paths (spec §7, §16).
- Select the protocol explicitly per profile and never downgrade silently (§5).
- Always verify broker trust and host name (§7).
- Connect, certificate loading, disconnect and reconnect run off the UI thread (§7).
- Copy for errors and labels is taken verbatim from the mockup where the mockup has it.
- Comments only where the *why* is non-obvious. No logging framework other than JBoss Logging (added in slice 4; use none before then).

## Review Focus

1. **Paths with spaces and non-ASCII characters** (Windows user folders such as `C:\Users\Jürgen Ö\certs\client.pfx`): profiles must round-trip and certificates must load. Tests are in tasks 3 and 4.
2. **One PEM file holding both certificate and key** (common in internal setups): selecting the same file for "Certificate or chain" and "Private key" must work. Test is in task 4.
3. **PEM files with a UTF-8 BOM or CRLF line endings** (exported on Windows) must parse. Test is in task 4.
4. **Profile switch while a connect is still in flight:** the late connection must be closed and must not change state or deliver messages. Test is in task 6.
5. **Unreachable broker** (closed port or unknown host) must end in `Error` with an actionable message within the 10 s connect timeout, never hang in `Connecting`. Test is in task 6, with the integration check in task 5.

---

### Task 1: Project skeleton, theme, app window

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, Gradle wrapper (`gradle wrapper`), `.gitignore` (build/, .gradle/, .idea/, *.iml, out/)
- Create: `src/main/kotlin/app/mqttexplorer/Main.kt`
- Create: `src/main/kotlin/app/mqttexplorer/ui/theme/Tokens.kt`, `ui/theme/AppTheme.kt`
- Create: `src/main/resources/fonts/Inter-{Regular,Medium,SemiBold}.ttf`, `JetBrainsMono-{Regular,Medium}.ttf` (both OFL; add `src/main/resources/fonts/OFL.txt`)
- Create: `src/main/kotlin/app/mqttexplorer/ui/AppWindow.kt` (layout frame with placeholder regions)
- Test: `src/test/kotlin/app/mqttexplorer/ui/AppWindowTest.kt`

**Interfaces:**
- Produces: `object Tokens` (colors and type below), `@Composable fun AppTheme(content: @Composable () -> Unit)`, `@Composable fun AppWindowContent(topBar: @Composable () -> Unit, subscriptions: @Composable () -> Unit, left: @Composable () -> Unit, right: @Composable () -> Unit, status: @Composable () -> Unit)`. Later slices fill the slots.
- Gradle tasks: `test` (unit, excludes tag `integration`), `integrationTest` (only tag `integration`), `run`.

- [ ] **Step 1:** Confirm decision D6 (Material 3 + custom tokens) with the user if it is still "Proposed" in the master log.
- [ ] **Step 2:** Create the Gradle build with the Kotlin JVM, Kotlin Compose compiler and `org.jetbrains.compose` plugins. Dependencies: `compose.desktop.currentOs`, `compose.material3`, kotlinx-coroutines-core and -swing, hivemq-mqtt-client, bcprov/bcpkix-jdk18on, jackson-module-kotlin, jackson-core. Test dependencies: kotlin-test-junit5, `compose.uiTest`, kotlinx-coroutines-test, testcontainers-junit-jupiter, testcontainers-hivemq. `run` gets the JVM args `-Xmx2g`. Register `integrationTest` as a `Test` task with `useJUnitPlatform { includeTags("integration") }` and exclude that tag from `test`.
- [ ] **Step 3: Write the failing test**

```kotlin
class AppWindowTest {
    @OptIn(ExperimentalTestApi::class)
    @Test fun `window shows the five agreed regions`() = runComposeUiTest {
        setContent { AppTheme { AppWindowContent(
            topBar = { Text("top") }, subscriptions = { Text("subs") },
            left = { Text("left") }, right = { Text("right") }, status = { Text("status") }) } }
        listOf("top", "subs", "left", "right", "status").forEach { onNodeWithText(it).assertIsDisplayed() }
    }
    @Test fun `tokens match the agreed mockup`() {
        assertEquals(Color(0xFF1E1F22), Tokens.bg); assertEquals(Color(0xFF3574F0), Tokens.accent)
        assertEquals(Color(0xFFE0B45A), Tokens.activity); assertEquals(Color(0xFFF75464), Tokens.err)
    }
}
```

- [ ] **Step 4:** Run `./gradlew test --tests '*AppWindowTest*'`. Expected: FAIL (unresolved references).
- [ ] **Step 5:** Implement `Tokens` with the mockup values: bg `#1E1F22`, panel `#2B2D30`, hover `#2E3034`, line `#393B40`, text `#DFE1E5`, muted `#9DA0A8`, faint `#6F737A`, accent `#3574F0`, accentSoft `#2E436E`, ok `#5FB865`, warn `#E5A84B`, err `#F75464`, activity `#E0B45A`, jsonKey `#C77DBB`, jsonString `#6AAB73`, jsonNumber `#2AACB8`, jsonLiteral `#CF8E6D`. Also `uiFont` (Inter, 13 sp base) and `monoFont` (JetBrains Mono, 12 sp). `AppTheme` maps them to a Material 3 `darkColorScheme`. `AppWindowContent` lays out a top bar, a subscription strip, a horizontal split (left 56 %, draggable 5 dp splitter, right) and a 26 dp status strip. `Main.kt` opens `Window(title = "MQTT Explorer")` sized 1600×900.
- [ ] **Step 6:** Run `./gradlew test`. Expected: PASS. Run `./gradlew run`. Expected: a dark window with five empty regions.
- [ ] **Step 7:** Commit: `git add -A && git commit -m "build: Compose Desktop skeleton with agreed theme tokens"`

---

### Task 2: Core types and topic rules

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/core/{Generation,MqttVersion,Qos,ByteSource,Payload,PublishProperties,MessageRecord,SubscriptionSpec,TopicNames,RuntimeLimits}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/core/{PayloadTest,TopicNamesTest}.kt`

**Interfaces:**
- Produces: the core types in master §4 (binding), plus:
  - `object TopicNames { fun levels(topic: String): List<String>; fun validateTopicName(topic: String): String?; fun validateFilter(filter: String): String?; fun matches(filter: String, topic: String): Boolean }`. The validators return `null` when valid, otherwise a user-facing message.
  - `data class RuntimeLimits(...)`, with every default from master §5 as a named property: `flushIntervalMs=250`, `maxPayloadBytes=26_214_400`, `editLimitBytes=1_000_000`, `formatBudgetBytes=16_000_000`, `wrapColumns=100`, `payloadBudgetBytes=536_870_912L`, `ingressMaxBytes=134_217_728L`, `ingressMaxCount=200_000`, `historyMaxCount=100_000`, `topologyMaxTopics=100_000`, `previewBytes=2_048`, `previewChars=140`. Its `init` enforces `flushIntervalMs in 1..1000`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `payload never exposes its array`() {
    val src = byteArrayOf(1, 2, 3); val p = Payload.takeOwnership(src)
    val copy = p.copyBytes(); copy[0] = 9
    assertEquals(1, p.byteAt(0)); assertEquals(3, p.size); assertEquals(0, Payload.utf8("").size)
}
@Test fun `levels keep empty levels and never normalize`() {
    assertEquals(listOf("", "a", "", "b", ""), TopicNames.levels("/a//b/"))
    assertEquals(listOf("Ä", " x "), TopicNames.levels("Ä/ x "))
}
@Test fun `topic name rules`() {
    assertNull(TopicNames.validateTopicName("plant/line-2/press"))
    assertNull(TopicNames.validateTopicName("a//b/"))
    assertEquals("Enter a topic.", TopicNames.validateTopicName(""))
    assertEquals("Wildcards (+ and #) can’t be used in a publish topic.", TopicNames.validateTopicName("a/+/b"))
    assertNotNull(TopicNames.validateTopicName("a\u0000b"))
    assertNotNull(TopicNames.validateTopicName("x".repeat(65_536)))
}
@Test fun `filter rules`() {
    assertNull(TopicNames.validateFilter("plant/#")); assertNull(TopicNames.validateFilter("+/+/state"))
    assertEquals("# must be a whole level and the last one.", TopicNames.validateFilter("plant/#/x"))
    assertEquals("# must be a whole level and the last one.", TopicNames.validateFilter("plant#"))
    assertEquals("+ must be a whole level.", TopicNames.validateFilter("plant+/x"))
    assertEquals("Enter a topic filter.", TopicNames.validateFilter(""))
}
@Test fun `matching follows MQTT including dollar topics`() {
    assertTrue(TopicNames.matches("plant/#", "plant")); assertTrue(TopicNames.matches("plant/#", "plant/a/b"))
    assertTrue(TopicNames.matches("+/state", "/state")); assertFalse(TopicNames.matches("+/state", "a/b/state"))
    assertFalse(TopicNames.matches("#", "\$SYS/broker")); assertFalse(TopicNames.matches("+/broker", "\$SYS/broker"))
}
```

- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.core.*'`. Expected: FAIL.
- [ ] **Step 3:** Implement the types. `levels` is `topic.split('/')` (Kotlin keeps empty strings). The length limit is 65,535 UTF-8 bytes. A topic name containing U+0000 is rejected with "Topics can’t contain the null character (U+0000)."
- [ ] **Step 4:** Run the same command. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -am "feat(core): shared types and MQTT topic rules"` (add new files first).

---

### Task 3: Profiles model, validation and store

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/profiles/{EnvironmentProfile,ProfilesDocument,ProfileStore,ProfileValidator,ConfigLocation}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/profiles/{ProfileStoreTest,ProfileValidatorTest,ConfigLocationTest}.kt`

**Interfaces:**
- Consumes: `MqttVersion`, `SubscriptionSpec`, `TopicNames.validateFilter` (task 2).
- Produces:
  - `data class EnvironmentProfile(val id: String, val name: String, val host: String, val port: Int, val clientId: String, val version: MqttVersion, val trust: TrustConfig, val identity: IdentityReference, val username: String?, val subscriptions: List<SubscriptionSpec>)`
  - `sealed interface TrustConfig { data class CaFile(val path: Path); data object SystemStore }`
  - `sealed interface IdentityReference { data class PemFiles(val certificateChain: Path, val privateKey: Path); data class Pkcs12(val bundle: Path, val alias: String?) }`
  - `data class ProfilesDocument(val schemaVersion: Int = 1, val profiles: List<EnvironmentProfile>, val lastActiveProfileId: String?, val window: WindowSettings? = null)`, `data class WindowSettings(val width: Int, val height: Int, val treeWidthFraction: Float)`
  - `class ProfileStore(val file: Path) { fun load(): ProfileLoadResult; fun save(doc: ProfilesDocument); fun quarantineBrokenFile(): Path }`
  - `sealed interface ProfileLoadResult { data class Loaded(val doc: ProfilesDocument); data object NotFound; data class Malformed(val message: String) }`
  - `object ProfileValidator { fun validate(all: List<EnvironmentProfile>, p: EnvironmentProfile): List<FieldError> }`, `data class FieldError(val field: String, val message: String)`
  - `object ConfigLocation { fun profilesFile(osName: String = System.getProperty("os.name"), env: Map<String, String> = System.getenv(), home: Path = Path(System.getProperty("user.home"))): Path }`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `round trips non-ascii paths and keeps no secrets`(@TempDir dir: Path) {
    val store = ProfileStore(dir.resolve("profiles.json"))
    val p = sampleProfile(identity = IdentityReference.Pkcs12(Path("C:/Users/Jürgen Ö/certs/client one.pfx"), "explorer"))
    store.save(ProfilesDocument(profiles = listOf(p), lastActiveProfileId = p.id))
    assertEquals(p, (store.load() as ProfileLoadResult.Loaded).doc.profiles.single())
    val json = store.file.readText()
    assertFalse(json.contains("password", ignoreCase = true)); assertTrue(json.contains("\"schemaVersion\" : 1") || json.contains("\"schemaVersion\":1"))
    assertEquals(listOf("profiles.json"), dir.listDirectoryEntries().map { it.name })   // no temp file left
}
@Test fun `malformed file is reported and never overwritten`(@TempDir dir: Path) {
    val f = dir.resolve("profiles.json").apply { writeText("{ broken") }
    assertIs<ProfileLoadResult.Malformed>(ProfileStore(f).load())
    assertEquals("{ broken", f.readText())
    val moved = ProfileStore(f).quarantineBrokenFile()
    assertTrue(moved.name.startsWith("profiles.json.broken-")); assertFalse(f.exists())
}
@Test fun `validator messages`() {
    val ok = sampleProfile()
    assertEquals(emptyList(), ProfileValidator.validate(listOf(ok), ok))
    assertEquals(FieldError("host", "Enter the broker host."), ProfileValidator.validate(listOf(ok), ok.copy(host = "")).single())
    assertEquals(FieldError("port", "Enter a port from 1 to 65535."), ProfileValidator.validate(listOf(ok), ok.copy(port = 0)).single())
    assertEquals(FieldError("subscriptions", "plant/# is listed twice."),
        ProfileValidator.validate(listOf(ok), ok.copy(subscriptions = List(2) { SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE) })).single())
    val other = ok.copy(id = "2")
    assertEquals(FieldError("name", "Another profile is already called prod-eu."), ProfileValidator.validate(listOf(ok, other), other).single())
}
@Test fun `config location per OS`() {
    assertEquals(Path("/x/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Linux", mapOf("XDG_CONFIG_HOME" to "/x"), Path("/h")))
    assertEquals(Path("/h/.config/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Linux", emptyMap(), Path("/h")))
    assertEquals(Path("C:/A/mqtt-explorer/profiles.json"), ConfigLocation.profilesFile("Windows 11", mapOf("APPDATA" to "C:/A"), Path("/h")))
}
```

Other validator messages (one test each): name empty → "Enter a name."; clientId empty → "Enter a client ID."; PEM paths missing → field `identity`, "Choose a certificate and a private key."; PFX path missing → "Choose a PKCS#12 / PFX bundle."; CA file missing with `CaFile` → field `trust`, "Choose a CA certificate or use the operating system trust store."; invalid filter → the `TopicNames.validateFilter` message.

- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.profiles.*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with Jackson (pretty-printed, `Path` serialized as its string, sealed types with a `"type"` discriminator). `save` writes `profiles.json.tmp` in the same directory, then calls `Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING)`. It creates parent directories. `quarantineBrokenFile` renames to `profiles.json.broken-<yyyyMMdd-HHmmss>`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(profiles): profile model, validation and atomic JSON store"`

---

### Task 4: TLS material loading and file checks

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/tls/{TlsMaterialLoader,TlsMaterial,TlsError,FileCheck}.kt`
- Create: `src/test/kotlin/app/mqttexplorer/testing/TestPki.kt` (BouncyCastle test PKI; reused by tasks 5–8 and slice 3)
- Test: `src/test/kotlin/app/mqttexplorer/tls/TlsMaterialLoaderTest.kt`

**Interfaces:**
- Consumes: `TrustConfig`, `IdentityReference` (task 3).
- Produces:
  - `class TlsMaterialLoader { fun inspect(path: Path, kind: FileKind): FileCheck; fun listAliases(bundle: Path, password: CharArray): List<String>; fun load(trust: TrustConfig, identity: IdentityReference, secret: CharArray?): TlsMaterial }`. `load` throws `TlsException(error: TlsError)`.
  - `enum class FileKind { CA_CERTIFICATE, CERTIFICATE_CHAIN, PRIVATE_KEY, PKCS12 }`
  - `sealed interface FileCheck { data class Ok(val summary: String); data class Problem(val message: String) }`
  - `data class TlsMaterial(val keyManagerFactory: KeyManagerFactory, val trustManagerFactory: TrustManagerFactory?)`. `null` means the OS/JDK default trust store.
  - `sealed interface TlsError { val message: String }` with `FileMissing(path)`, `Unreadable(path, reason)`, `PasswordRequired(path)`, `WrongPassword(path)`, `NoPrivateKey(path)`, `KeyDoesNotMatchCertificate`, `AliasNotFound(alias, available)`, `MultipleIdentities(available)`.
  - Test helper: `class TestPki(dir: Path) { val ca; fun serverCert(san: String): Issued; fun clientCert(cn: String, ca: Ca = this.ca): Issued; fun writePem(issued, keyFormat: KeyFormat, password: CharArray? = null): PemFiles; fun writePkcs12(vararg entries: Pair<String, Issued>, password: CharArray): Path; fun writeCombinedPem(issued): Path }`, `enum class KeyFormat { PKCS8, PKCS1_RSA, SEC1_EC, PKCS8_ENCRYPTED }`.

- [ ] **Step 1: Write the failing tests** (`@TempDir dir`, `val pki = TestPki(dir)`)

```kotlin
@ParameterizedTest @EnumSource(KeyFormat::class)
fun `loads PEM identities in every supported key format`(fmt: KeyFormat) {
    val files = pki.writePem(pki.clientCert("explorer"), fmt, password = if (fmt == KeyFormat.PKCS8_ENCRYPTED) "pw".toCharArray() else null)
    val m = TlsMaterialLoader().load(TrustConfig.CaFile(pki.caPem), IdentityReference.PemFiles(files.cert, files.key),
        if (fmt == KeyFormat.PKCS8_ENCRYPTED) "pw".toCharArray() else null)
    assertNotNull((m.keyManagerFactory.keyManagers.single() as X509KeyManager).getPrivateKey("explorer") ?: firstKey(m))
}
@Test fun `combined PEM, BOM and CRLF are accepted`() {
    val combined = pki.writeCombinedPem(pki.clientCert("explorer"))
    val crlfBom = dir.resolve("bom.pem").apply { writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + combined.readText().replace("\n", "\r\n").toByteArray()) }
    TlsMaterialLoader().load(TrustConfig.SystemStore, IdentityReference.PemFiles(crlfBom, crlfBom), null)
}
@Test fun `pkcs12 alias selection and errors`() {
    val pw = "s3cret".toCharArray()
    val two = pki.writePkcs12("explorer" to pki.clientCert("explorer"), "ops-legacy" to pki.clientCert("ops"), password = pw)
    val loader = TlsMaterialLoader()
    assertEquals(listOf("explorer", "ops-legacy"), loader.listAliases(two, pw).sorted())
    assertIs<TlsError.MultipleIdentities>(assertFailsWith<TlsException> { loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, null), pw) }.error)
    assertIs<TlsError.WrongPassword>(assertFailsWith<TlsException> { loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "explorer"), "nope".toCharArray()) }.error)
    assertIs<TlsError.AliasNotFound>(assertFailsWith<TlsException> { loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "x"), pw) }.error)
    val m = loader.load(TrustConfig.SystemStore, IdentityReference.Pkcs12(two, "ops-legacy"), pw)
    assertEquals("CN=ops", (m.keyManagerFactory.keyManagers.single() as X509KeyManager).let { km -> km.getCertificateChain(km.getClientAliases("RSA", null).single()).first().subjectX500Principal.name })
}
@Test fun `mismatched key, missing file, encrypted key without password`() { /* KeyDoesNotMatchCertificate, FileMissing, PasswordRequired */ }
@Test fun `file check summaries`() {
    val ok = TlsMaterialLoader().inspect(pki.writePem(pki.clientCert("mqtt-explorer"), KeyFormat.PKCS8).cert, FileKind.CERTIFICATE_CHAIN)
    assertTrue((ok as FileCheck.Ok).summary.matches(Regex("✓ Certificate chain with 2 certificates · CN=mqtt-explorer · valid until \\d{4}-\\d{2}-\\d{2}")))
    assertEquals(FileCheck.Problem("File not found. Check the path or choose the file again."), TlsMaterialLoader().inspect(dir.resolve("missing.pem"), FileKind.PRIVATE_KEY))
}
```

Summary formats (from the mockup): CA → `✓ X.509 CA certificate · <CN> · valid until <date>`. Key → `✓ Private key, <PKCS#8|PKCS#1|SEC1>, <unencrypted|encrypted> · <RSA 2048|EC P-256>`. PKCS#12 → `✓ PKCS#12 bundle · password is asked when connecting`.

- [ ] **Step 2:** Run `./gradlew test --tests '*TlsMaterialLoaderTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with BouncyCastle `PEMParser` + `JcaPEMKeyConverter` (decrypt encrypted PKCS#8 with `JceOpenSSLPKCS8DecryptorProviderBuilder` and legacy encrypted PEM with `JcePEMDecryptorProviderBuilder`). Strip a leading BOM before parsing. Build an in-memory `PKCS12` `KeyStore` holding exactly one key entry, which is the chosen alias for PFX. Check that the key matches the certificate by comparing public keys. `WrongPassword` is detected from `UnrecoverableKeyException` or a cause chain containing `BadPaddingException`/"mac check failed". `TrustConfig.CaFile` builds a trust store from every certificate in the file.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(tls): PEM and PKCS#12 identity loading with actionable errors"`

---

### Task 5: MQTT connection abstraction on HiveMQ (MQTT 5 and 3.1.1)

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/mqtt/{MqttConnection,MqttConnectionFactory,HiveMq5Connection,HiveMq3Connection,ConnectError,BrokerCapabilities,PropertyMapping}.kt`
- Create: `src/test/kotlin/app/mqttexplorer/testing/HiveMqTlsBroker.kt` (Testcontainers fixture)
- Test: `src/test/kotlin/app/mqttexplorer/mqtt/HiveMqConnectionIT.kt` (`@Tag("integration")`)

**Interfaces:**
- Consumes: `EnvironmentProfile`, `TlsMaterial`, core types.
- Produces:
  - `interface MqttConnection { val version: MqttVersion; val generation: Generation; suspend fun connect(): ConnectResult; suspend fun disconnect(); suspend fun subscribe(specs: List<SubscriptionSpec>): List<SubscribeOutcome>; suspend fun unsubscribe(filters: List<String>): List<UnsubscribeOutcome> }`. Slice 3 adds `suspend fun publish(request: PublishRequest): PublishOutcome`.
  - `fun interface MqttConnectionFactory { fun create(profile: EnvironmentProfile, tls: TlsMaterial, generation: Generation, username: String?, password: CharArray?, listener: ConnectionListener): MqttConnection }`
  - `interface ConnectionListener { fun onMessage(record: MessageRecord); fun onConnectionLost(cause: Throwable?) }`. `onMessage` runs on HiveMQ threads and must stay minimal.
  - `sealed interface ConnectResult { data class Connected(val capabilities: BrokerCapabilities); data class Failed(val error: ConnectError) }`
  - `sealed interface ConnectError { val message: String }` with `UntrustedServer`, `HostnameMismatch(host)`, `ClientCertificateRejected`, `Refused(reason: String)`, `Unreachable(host, port)`, `Timeout`, `Tls(TlsError)`.
  - `data class BrokerCapabilities(val maximumQos: Qos?, val retainAvailable: Boolean?, val maximumPacketSize: Long?)`. Every field is `null` on 3.1.1.
  - `sealed interface SubscribeOutcome { val filter: String; data class Granted(filter, qos: Qos); data class Refused(filter, reason: String) }`, `UnsubscribeOutcome` analogous.
  - Test fixture: `class HiveMqTlsBroker(pki: TestPki, serverSan: String = "localhost") : AutoCloseable { val host: String; val port: Int; fun start() }`

- [ ] **Step 1:** Write the fixture. It generates a server cert (SAN = `serverSan`) and writes a `keystore.jks` and `truststore.jks` (trusting `pki.ca`). It writes a HiveMQ `config.xml` with a `<tls-tcp-listener>` on 8883 and `<client-authentication-mode>REQUIRED</client-authentication-mode>`, then starts `HiveMQContainer(DockerImageName.parse("hivemq/hivemq-ce:<pinned tag>"))` with the config and stores mounted and 8883 exposed.
- [ ] **Step 2: Write the failing integration tests**

```kotlin
@Test fun `mqtt 5 over mTLS with PEM connects and receives properties`()   // second client publishes with user props [a=1, a=2], contentType, expiry 60, correlation bytes [0,1,2]; assert MessageRecord fields, user property order and duplicates kept
@Test fun `mqtt 3_1_1 over mTLS with PFX connects and receives`()          // properties == null, retain flag mapped
@Test fun `wrong host name is reported`()       // broker with serverSan = "wrong.example" → Failed(HostnameMismatch("localhost"))
@Test fun `untrusted broker is reported`()     // client trusts a different CA → Failed(UntrustedServer)
@Test fun `foreign client certificate is reported`()  // client cert issued by another CA → Failed(ClientCertificateRejected)
@Test fun `closed port is unreachable within the timeout`()  // port of a stopped container → Failed(Unreachable) in < 11 s
@Test fun `subscribe returns granted qos per filter`()
```

- [ ] **Step 3:** Run `./gradlew integrationTest --tests '*HiveMqConnectionIT*'`. Expected: FAIL.
- [ ] **Step 4:** Implement `HiveMq5Connection`/`HiveMq3Connection` with `MqttClient.builder().useMqttVersion5()` / `useMqttVersion3()`. Use the `sslConfig(...)` with key and trust manager factories, plus an explicit `HostnameVerifier` that performs HTTPS-style identity checks so verification does not depend on library defaults. Clean start per D7 and a 10 s connect timeout. Register the publish callback with `toAsync().publishes(MqttGlobalPublishFilter.ALL, cb)`. The callback builds a `MessageRecord`: `receiveId` comes from an `AtomicLong` shared by the factory, `Payload.takeOwnership(publish.payloadAsBytes)`, and `Instant.now()` / `System.nanoTime()`. `PropertyMapping` maps MQTT 5 publish properties to `PublishProperties`. Map `SSLHandshakeException` cause chains to `UntrustedServer` (`CertPathValidatorException`), `HostnameMismatch` (`CertificateException` from the verifier) or `ClientCertificateRejected` (server alert after a sent client certificate).
- [ ] **Step 5:** Run the integration tests. Expected: PASS. Then run `./gradlew test`. Expected: PASS (integration tests excluded).
- [ ] **Step 6:** Commit: `git commit -m "feat(mqtt): HiveMQ MQTT 5/3.1.1 connections over mTLS"`

---

### Task 6: Connection manager — lifecycle, generation, reconnect, secrets

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/mqtt/{ConnectionManager,ConnectionState,BackoffPolicy,SessionSecrets}.kt`
- Create: `src/test/kotlin/app/mqttexplorer/testing/FakeMqttConnection.kt`
- Test: `src/test/kotlin/app/mqttexplorer/mqtt/ConnectionManagerTest.kt`

**Interfaces:**
- Consumes: `MqttConnectionFactory`, `TlsMaterialLoader`, `EnvironmentProfile`.
- Produces:
  - `class ConnectionManager(factory: MqttConnectionFactory, tls: TlsMaterialLoader, secrets: SessionSecrets, scope: CoroutineScope, backoff: BackoffPolicy = BackoffPolicy())` with `val state: StateFlow<ConnectionState>`, `val generation: StateFlow<Generation>`, `val workspaceResets: SharedFlow<Generation>`, `fun connect(profile: EnvironmentProfile)`, `fun disconnect()`, `fun switchTo(profile: EnvironmentProfile)`, `fun provideSecret(profileId: String, kind: SecretKind, value: CharArray)`, `fun addMessageSink(sink: (MessageRecord) -> Unit)`, `val activeConnection: MqttConnection?`.
  - `sealed interface ConnectionState { data object Disconnected; data class SecretRequired(val profileId: String, val kind: SecretKind, val file: Path?, val error: String?); data class Connecting(val profileId: String); data class Connected(val profileId: String, val version: MqttVersion, val capabilities: BrokerCapabilities); data class Reconnecting(val profileId: String, val attempt: Int, val nextAttemptInMs: Long); data object Disconnecting; data class Error(val profileId: String, val error: ConnectError) }`
  - `enum class SecretKind { BUNDLE_PASSWORD, KEY_PASSWORD, USERNAME_PASSWORD }`, `class SessionSecrets { fun get(profileId: String, kind: SecretKind): CharArray?; fun put(...); fun forget(profileId: String); fun clearAll() }` (memory only; arrays zeroed on clear).
  - `data class BackoffPolicy(val initialMs: Long = 1_000, val maxMs: Long = 30_000, val maxAttempts: Int = 10) { fun delayFor(attempt: Int): Long }` (doubling, capped).

- [ ] **Step 1:** Confirm D7 and D8 with the user if they are still "Proposed".
- [ ] **Step 2: Write the failing tests** (`runTest` with virtual time, `FakeMqttConnection` scripted per call)

```kotlin
@Test fun `connect emits Connecting then Connected`()
@Test fun `PFX without a cached password asks for it, wrong password asks again with the error`() {
    // state == SecretRequired(id, BUNDLE_PASSWORD, path, null); provideSecret("wrong") → SecretRequired(..., error = "Wrong password. The bundle could not be opened.")
}
@Test fun `lost connection reconnects with backoff 1s 2s 4s and gives up after 10 attempts`()   // Reconnecting(attempt=1, 1000) … then Error
@Test fun `user disconnect cancels pending reconnect`()
@Test fun `switch increments generation, emits workspace reset and closes the old connection`()
@Test fun `late connect result after switch is closed and ignored`()        // Review Focus 4
@Test fun `messages from an old generation are dropped`()                   // sink never sees generation N-1 records after switch
@Test fun `unreachable broker ends in Error, not Connecting`()               // Review Focus 5
@Test fun `reconnect to the same profile keeps the generation`()            // spec §5: runtime data retained through reconnect
```

- [ ] **Step 3:** Run `./gradlew test --tests '*ConnectionManagerTest*'`. Expected: FAIL.
- [ ] **Step 4:** Implement. All operations run on a `Mutex`-serialized coroutine in `scope` (on `Dispatchers.IO` for TLS loading). `switchTo` increments `generation` *before* the new connection is created. Every listener callback checks `record.generation == generation.value` before forwarding to sinks.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `git commit -m "feat(mqtt): connection lifecycle with generations and bounded reconnect"`

---

### Task 7: Subscription manager

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/mqtt/{SubscriptionManager,SubscriptionState}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/mqtt/SubscriptionManagerTest.kt`

**Interfaces:**
- Consumes: `ConnectionManager.state`, `ConnectionManager.activeConnection`, `TopicNames.validateFilter`.
- Produces:
  - `class SubscriptionManager(connections: ConnectionManager, scope: CoroutineScope)` with `val subscriptions: StateFlow<List<SubscriptionState>>`, `fun load(desired: List<SubscriptionSpec>)`, `fun add(spec: SubscriptionSpec): String?`, `fun edit(oldFilter: String, new: SubscriptionSpec): String?`, `fun remove(filter: String)`, `fun matchesActive(topic: String): Boolean`. The methods return `null` on acceptance, otherwise the user-facing error.
  - `data class SubscriptionState(val spec: SubscriptionSpec, val status: SubscriptionStatus)`; `sealed interface SubscriptionStatus { data object NotSubscribed; data object Pending; data class Active(val granted: Qos); data class Failed(val reason: String); data object Removing }`

- [ ] **Step 1: Write the failing tests** (fake connection)

```kotlin
@Test fun `duplicate and invalid filters are refused with mockup copy`() {
    assertEquals("plant/# is already in the list.", mgr.add(SubscriptionSpec("plant/#", Qos.AT_LEAST_ONCE)))
    assertEquals("# must be a whole level and the last one.", mgr.add(SubscriptionSpec("a/#/b", Qos.AT_MOST_ONCE)))
}
@Test fun `connect subscribes all desired filters and shows partial failure`()   // fake grants plant/#, refuses fleet/# (MQTT 3: "Refused by broker (SUBACK 0x80)"; MQTT 5: "Not authorized (0x87)")
@Test fun `edit is unsubscribe then subscribe and a failed subscribe stays visible`()
@Test fun `remove shows Removing then disappears`()
@Test fun `reconnect re-sends desired filters, ignoring session present`()
@Test fun `disconnect resets every status to NotSubscribed`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*SubscriptionManagerTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. Map MQTT 5 SUBACK reason codes to `"<Readable name> (0x<hex>)"` (for example `NOT_AUTHORIZED` → "Not authorized (0x87)"). Map MQTT 3 failure (0x80) to "Refused by broker (SUBACK 0x80)". Changes made in the strip affect the running session only and are not written back to the profile (agreed: the profile dialog edits saved filters).
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(mqtt): desired vs effective subscriptions with partial failures"`

---

### Task 8: UI — connection bar, subscription strip, profile dialog, password prompt

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/AppGraph.kt` (wires store, loader, managers, scopes)
- Create: `src/main/kotlin/app/mqttexplorer/ui/connection/ConnectionBar.kt`
- Create: `src/main/kotlin/app/mqttexplorer/ui/subscriptions/SubscriptionStrip.kt`
- Create: `src/main/kotlin/app/mqttexplorer/ui/profiles/{ProfilesDialogState,ProfilesDialog,PasswordPrompt,ConfigErrorBanner}.kt`
- Modify: `src/main/kotlin/app/mqttexplorer/Main.kt`
- Test: `src/test/kotlin/app/mqttexplorer/ui/profiles/{ProfilesDialogStateTest,ProfilesDialogUiTest}.kt`, `ui/subscriptions/SubscriptionStripUiTest.kt`

**Interfaces:**
- Consumes: everything from tasks 3–7.
- Produces: `class AppGraph(limits: RuntimeLimits = RuntimeLimits())`, which exposes `profileStore`, `tlsLoader`, `connections`, `subscriptions`, `appScope`. Slices 2 and 3 add their components here. `class ProfilesDialogState(initial: List<EnvironmentProfile>, activeProfileId: String?, tls: TlsMaterialLoader)` has `selected`, `profiles`, `error`, `fileChecks`, `fun newProfile()`, `fun duplicate()`, `fun delete()`, `fun update(transform: (EnvironmentProfile) -> EnvironmentProfile)`, `fun save(): List<EnvironmentProfile>?` (`null` = blocked by errors).

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `cannot delete the active profile`() {
    s.select(activeId); s.delete()
    assertEquals("This is the active profile. Switch to another profile before deleting it.", s.error)
}
@Test fun `duplicate appends copy and gets a fresh id`()   // name "prod-eu (copy)"
@Test fun `save is blocked by validation and selects the offending profile`()   // uses ProfileValidator messages
@Test fun `file checks update when a path changes`()      // TestPki file → FileCheck.Ok summary; missing → Problem
@Test fun `password prompt shows wrong-password error and stays open`()   // runComposeUiTest: state SecretRequired(error=...) → text visible; Cancel → Disconnected
@Test fun `strip shows failed filter reason and blocks duplicates`()      // runComposeUiTest
```

- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.ui.*'`. Expected: FAIL.
- [ ] **Step 3:** Implement per mockup:
  - **Connection bar:** profile dropdown, mono host:port, protocol chip ("MQTT 5"/"MQTT 3.1.1"), identity chip ("mTLS · <file> (alias <a>)" or "mTLS · <cert> + <key>"), state dot and text, Connect/Disconnect, "Edit profiles…".
  - **Subscription strip:** chips "<filter> QoS n ✓ active / … pending / ✕ <reason> / not subscribed", ×, add field with placeholder "Add filter, e.g. plant/+/press/#", QoS select, "Subscribe", Hide/Show with the summary "N filters · N active · N failed".
  - **Profile dialog:** a `DialogWindow` titled "Environment profiles" with sections Connection / Server trust / Client certificate (mTLS) / Username (optional, in addition to mTLS) / Subscriptions. File pickers use `java.awt.FileDialog`. The hint texts are verbatim from the mockup, and the footer reads "Saved to <ConfigLocation path>. No messages, passwords, or keys are stored."
  - **Password prompt:** titled "Password for <file>", with the copy "Needed to connect to <profile>. It is kept in memory until the app closes and is never saved." and the buttons "Cancel" / "Unlock and connect".
  - **Malformed config:** a banner showing `ProfileLoadResult.Malformed.message` with the action "Move the broken file aside and start with no profiles" (`quarantineBrokenFile`).
  - **Saving:** Save while connected to an edited active profile shows "Profiles saved. Changes to <name> apply after you reconnect."
  - **Window settings:** window size and splitter fraction are saved to `ProfilesDocument.window` on exit and restored on start (non-message settings, spec §16).
- [ ] **Step 4:** Run the tests. Expected: PASS. Run `./gradlew run` and walk through the flow: create a profile, then Connect, the password prompt, Connected, add a filter, Hide.
- [ ] **Step 5:** Commit: `git commit -m "feat(ui): connection bar, subscription strip, profile dialog, password prompt"`

---

### Task 9: Slice 1 exit gate

**Files:**
- Create: `docs/evidence/slice-1.md`

- [ ] **Step 1:** Run `./gradlew test integrationTest`. Expected: all tests pass. Paste the summary into the evidence file.
- [ ] **Step 2:** On Linux, connect to a real internal HiveMQ environment twice: once with a PEM profile and once with a password-protected PFX profile. Record the state transitions and a screenshot of the connected bar and active subscriptions.
- [ ] **Step 3:** Repeat step 2 on Windows from `./gradlew run` (paths containing a space). Record the results.
- [ ] **Step 4:** Restart the app and check that profiles are restored and passwords are asked for again (spec §9 "Restart restores configured profiles").
- [ ] **Step 5:** Update the master status board (slice 1 → Done) and the decision log (D6–D9 confirmed or changed). Commit: `git commit -m "docs: slice 1 evidence and status"`
