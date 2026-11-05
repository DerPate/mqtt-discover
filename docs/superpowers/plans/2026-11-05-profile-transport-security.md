# Profile Transport and Security Modes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Profiles connect over TCP or WebSocket with no security, TLS (server-verified only) or mTLS. Existing profiles keep loading as TCP + mTLS.

**Architecture:** `EnvironmentProfile` gains `transport` and `security`, and `trust`/`identity` become nullable. `TlsMaterialLoader.load(profile, secret)` returns `null` for no security and a material without a key manager for TLS. `HiveMqConnectionFactory.transport` adds `sslConfig` and `webSocketConfig` per mode. The dialog working copy keeps values typed into hidden sections, and `EnvironmentProfile.normalized()` strips them on save.

**Tech Stack:** Kotlin, Compose Desktop, HiveMQ MQTT Client 1.4.x (`MqttWebSocketConfig`), Jackson Kotlin module, JUnit 5, Testcontainers HiveMQ CE `2026.5`.

**Spec:** `docs/superpowers/specs/2026-11-05-profile-transport-security-design.md`

## Global Constraints

- Old `profiles.json` (schemaVersion 1, no `transport`/`security`) loads as TCP + mTLS with unchanged meaning. New saves write `schemaVersion` 2.
- Broker certificate and host name are always verified in TLS and mTLS modes. No trust-all option.
- No fallback: TLS/mTLS never falls back to plain, and WebSocket never falls back to TCP.
- Default ports: TCP/None 1883, TCP/TLS or mTLS 8883, WebSocket/None 8080, WebSocket/TLS or mTLS 8443. Default WebSocket path `/mqtt`.
- "Local" host: case-insensitive `localhost`, any IPv4 `127.x.x.x`, `::1`, `[::1]`. No DNS lookup.
- Copy (exact strings): `Connected (unencrypted)`, chip `No TLS`, `TLS · <CA file name>`, `TLS · system trust`, `mTLS · …` (unchanged), username legend `(optional)`, About tag line `Desktop client for HiveMQ brokers`.
- No secrets are logged (`LoggingTest`). Connection logs name host, port, transport and security only.
- `./gradlew check` passes before every commit. No new detekt baseline entries.
- Conventional commit per task on branch `feat/profile-transport-security`.

## Review Focus

- WebSocket path typed without a leading slash (`mqtt`): validation rejects it with "The WebSocket path must start with /.", not a connect error.
- Switching an mTLS profile to None and back to mTLS in one dialog session: certificate paths are still there. After saving as None they are gone from the file.
- Profile with security None connecting while a key/bundle password is cached: no password prompt appears, and none is required.
- Host `LOCALHOST`, `127.0.1.1`, `[::1]` with None: green. `192.168.1.5` or `broker.local` with None: orange.
- A user-typed port (e.g. 1884) survives changing transport or security. A default port (8883) follows the change.

Each line has its test in the owning task (Tasks 2, 4, 6, 7).

---

### Task 1: Mockup, spec and decision log

**Files:**
- Modify: `mockup/layout-mockup.html` (profile dialog ~L911–1000, `PROFILES`/`CFG` samples ~L322, connection state rendering, About tag L1046)
- Modify: `mqtt-discover-design-spec.md` (§2 L20, §3 L45, §5 L57, §7 L195–197, §14 L361, FR-02 L317, UC-01 L301, architecture labels L254/L262/L284)
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` (decision log after D21, backlog entry)

- [ ] **Step 1: Mockup.** In the Connection fieldset after Protocol, add radios **Transport** (TCP / WebSocket) and, for WebSocket, a **Path** field (mono, default `/mqtt`). Then add a **Security** fieldset with radios None / TLS / mTLS and hint "Unencrypted: anyone on the network can read the traffic." for None. Show *Server trust* for TLS and mTLS and *Client certificate (mTLS)* only for mTLS. Change the Username legend to `(optional)`. Apply the default-port rule from Global Constraints in the radio handlers. Make the save check require a client certificate only for mTLS. Generate `ident` per the chip copy. Prefix the host with `ws://`/`wss://` and suffix the path for WebSocket. Add a local sample profile `localhost` (TCP, None, `localhost:1883`) and a remote unencrypted sample (`lab-ws`, WebSocket, None, `lab.internal:8080/mqtt`) whose connected state renders the orange dot and `Connected (unencrypted)`. Change the About tag line.
- [ ] **Step 2: Check the mockup's script parses:** extract the `<script>` body and run `node --check` on it, if node is installed. The visual review is the user's.
- [ ] **Step 3: Spec.** Replace "Mandatory mTLS connection support." with "Connections over TCP or WebSocket, secured with mTLS, TLS (server certificate verified) or unencrypted." In §5, list the profile fields `transport` (TCP/WebSocket + path) and `security` (None/TLS/mTLS). Rename §7 to "Connection security and lifecycle": state the three modes and that trust applies to TLS/mTLS and identity to mTLS only. Update §14 dialog, chip and orange-state text from the design. Update FR-02: "TCP or WebSocket; none, TLS, or mTLS using separate key/cert or PFX; broker identity validation whenever TLS is used". In UC-01, change "Load identity" to "Load TLS material if the profile uses TLS". Change the diagram labels "mTLS"/"MQTT over TLS" to "TLS/mTLS"/"MQTT over TCP or WebSocket, optionally TLS".
- [ ] **Step 4: Decision log.** Add `| D22 | Profile transport (TCP / WebSocket + path) and security (None / TLS / mTLS); profiles.json schemaVersion 2, v1 files read as TCP + mTLS; unencrypted connection to a non-local host shows "Connected (unencrypted)" in orange; design in docs/superpowers/specs/2026-11-05-profile-transport-security-design.md | Decided 2026-11-05 (user) | — |`. Add a backlog entry linking this plan.
- [ ] **Step 5: Commit** `docs: mockup and spec for profile transport and security modes (D22)`.
- [ ] **Step 6: Stop and ask the user to look at the mockup** before Task 6/7 (UI). Tasks 2–5 don't depend on the answer and may proceed.

### Task 2: Profile model and persistence

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/profiles/EnvironmentProfile.kt`, `ProfilesDocument.kt`, `ProfileStore.kt`
- Create: `src/main/kotlin/app/mqttdiscover/profiles/HostLocality.kt`
- Test: `src/test/kotlin/app/mqttdiscover/profiles/ProfileStoreTest.kt`, create `EnvironmentProfileTest.kt`, `HostLocalityTest.kt`; update `Samples.kt` only if needed to compile

**Interfaces:**
- Produces:
  - `sealed interface Transport { data object Tcp; data class WebSocket(val path: String = "/mqtt") }`. Jackson `type` names `tcp`, `webSocket`.
  - `enum class SecurityMode { NONE, TLS, MTLS }`
  - `EnvironmentProfile(... trust: TrustConfig?, identity: IdentityReference?, username, subscriptions, transport: Transport = Transport.Tcp, security: SecurityMode = SecurityMode.MTLS)`. The new parameters go last so existing positional constructions compile.
  - `fun EnvironmentProfile.normalized(): EnvironmentProfile`: `trust = null` for NONE, `identity = null` unless MTLS.
  - `val EnvironmentProfile.encrypted: Boolean` (`security != NONE`)
  - `fun defaultPort(transport: Transport, security: SecurityMode): Int` and `val DEFAULT_PORTS: Set<Int> = setOf(1883, 8883, 8080, 8443)`
  - `fun isLocalHost(host: String): Boolean`
  - `ProfilesDocument.schemaVersion` default `2`. `CURRENT_SCHEMA_VERSION = 2`

- [ ] **Step 1: Write failing tests**
  - `ProfileStoreTest`: `` `version 1 file loads as tcp mtls` ``. Write a literal v1 JSON (copy the shape `ProfileStore` writes today for `sampleProfile()`, `"schemaVersion": 1`, no transport/security), load it, and assert `transport == Transport.Tcp`, `security == SecurityMode.MTLS`, and trust/identity equal to the sample's.
  - `` `round trips every transport and security combination` ``: build 6 profiles (`Tcp`/`WebSocket("/ws")` × the 3 modes, each `.normalized()`), then save and load equal. The JSON contains `"schemaVersion" : 2`. A NONE profile has no `"trust"` or `"identity"` key, or they are null (assert that `loaded.trust == null`).
  - Update the existing `schemaVersion 1` regex assertion to `2`.
  - `EnvironmentProfileTest`: `normalized` drops trust and identity for NONE, drops only identity for TLS, and keeps both for MTLS. `defaultPort(Tcp, NONE)==1883`, `(Tcp, TLS)==8883`, `(Tcp, MTLS)==8883`, `(WebSocket(), NONE)==8080`, `(WebSocket(), TLS)==8443`.
  - `HostLocalityTest`: true for `localhost`, `LOCALHOST`, `127.0.0.1`, `127.0.1.1`, `::1`, `[::1]`, ` localhost ` (trimmed). False for `192.168.1.5`, `broker.local`, `localhost.example.com`, `127.0.0.1.nip.io`, `""`.
- [ ] **Step 2: Run** `./gradlew test --tests '*ProfileStoreTest*' --tests '*EnvironmentProfileTest*' --tests '*HostLocalityTest*'` and expect compile failure / FAIL.
- [ ] **Step 3: Implement.** Kotlin defaults let Jackson fill missing `transport`/`security` (KotlinModule already handles default parameters). Mark `trust`/`identity` with `@JsonInclude(NON_NULL)` or leave nulls (either passes the test). `isLocalHost`: trim, strip `[]`, lowercase, then compare with `localhost`/`::1` or match `^127(\.\d{1,3}){3}$`. Fix the compile errors this causes in main code: `ConnectionBar.identityLabel(active.identity)` and `ConnectionManager` get a temporary `!!` and are replaced in Tasks 4 and 7. Tests and load code that call `loader.load(p.trust, p.identity, …)` use `!!` until Task 4.
- [ ] **Step 4: Run** the same tests (PASS), then `./gradlew check`.
- [ ] **Step 5: Commit** `feat(profiles): transport and security mode in profiles, schema version 2 (D22)`.

### Task 3: Validation per mode

**Files:** Modify `src/main/kotlin/app/mqttdiscover/profiles/ProfileValidator.kt`. Test `ProfileValidatorTest.kt`.

- [ ] **Step 1: Failing tests**
  - NONE with `trust = null, identity = null`: no errors.
  - TLS with `identity = null`, valid CA: no errors. TLS with `trust = null`: a single `FieldError("trust", "Choose a CA certificate or use the operating system trust store.")`.
  - MTLS with `identity = null`: `FieldError("identity", "Choose a certificate and a private key.")`.
  - NONE with a blank `CaFile("")` left in the working copy: no trust error (validation ignores fields that don't apply).
  - `WebSocket("mqtt")` gives `FieldError("path", "The WebSocket path must start with /.")`. `WebSocket("")` gives the same. `WebSocket("/a b")` gives `FieldError("path", "The WebSocket path can't contain spaces.")`.
- [ ] **Step 2: Run** `./gradlew test --tests '*ProfileValidatorTest*'` and expect FAIL.
- [ ] **Step 3: Implement.** Check trust only when `security != NONE` (null counts as unset), identity only when `MTLS`, and the path only for `WebSocket`.
- [ ] **Step 4: Run** and expect PASS. Then `./gradlew check`.
- [ ] **Step 5: Commit** `feat(profiles): validate trust, identity and WebSocket path per security mode`.

### Task 4: TLS material and transport per mode

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/tls/TlsMaterial.kt`, `TlsMaterialLoader.kt`, `src/main/kotlin/app/mqttdiscover/mqtt/HiveMqConnectionFactory.kt`, `MqttConnection.kt` (factory interface), `ConnectionManager.kt`, `src/loadtest/kotlin/app/mqttdiscover/load/ScenarioRunner.kt`
- Test: `TlsMaterialLoaderTest.kt`, create `src/test/kotlin/app/mqttdiscover/mqtt/HiveMqConnectionFactoryTest.kt`, `ConnectionManagerTest.kt`; replace the `!!` call sites from Task 2 in tests

**Interfaces:**
- Consumes: Task 2 types.
- Produces:
  - `data class TlsMaterial(val keyManagerFactory: KeyManagerFactory?, val trustManagerFactory: TrustManagerFactory?)`
  - `TlsMaterialLoader.load(profile: EnvironmentProfile, secret: CharArray?): TlsMaterial?` returns `null` for NONE, `TlsMaterial(null, trust)` for TLS, and today's behavior for MTLS. The old `load(trust, identity, secret)` becomes private.
  - `MqttConnectionFactory.create(profile, tls: TlsMaterial?, generation, username, password, listener)`
  - `HiveMqConnectionFactory.transport(profile: EnvironmentProfile, tls: TlsMaterial?): MqttClientTransportConfig`

- [ ] **Step 1: Failing tests**
  - `TlsMaterialLoaderTest`: NONE profile → `null`, and no file is touched (point trust/identity at missing paths and expect no exception). TLS profile with CA file → `keyManagerFactory == null`, `trustManagerFactory != null`. TLS profile with an identity left over at missing paths → no `FileMissing`, because identity is ignored.
  - `HiveMqConnectionFactoryTest` (no broker; inspect `rawSslConfig`/`rawWebSocketConfig`, which return `Optional`):
    - Tcp/NONE: no SSL, no WebSocket.
    - Tcp/TLS: SSL present, `rawKeyManagerFactory` empty.
    - Tcp/MTLS: SSL with key manager.
    - WebSocket("/mqtt")/NONE: WebSocket present, `serverPath` equals what HiveMQ stores for `/mqtt` (check whether the builder strips the leading slash and assert the actual stored value; the connection must request `/mqtt`, which Task 5 proves). No SSL.
    - WebSocket/MTLS: both present.
  - `ConnectionManagerTest`: `` `profile without security connects without loading tls or asking for a key password` ``. A NONE profile whose identity points at a missing PFX gets a fake factory that records the `tls` argument. Expect the state to reach `Connected`, the recorded `tls == null`, and no `SecretRequired` state seen. Also a TLS profile with a `Pkcs12` identity left in: no `BUNDLE_PASSWORD` prompt.
- [ ] **Step 2: Run** `./gradlew test --tests '*TlsMaterialLoaderTest*' --tests '*HiveMqConnectionFactoryTest*' --tests '*ConnectionManagerTest*'` and expect FAIL.
- [ ] **Step 3: Implement.** In `ConnectionManager.establishAndConnect`, ask for the key/bundle secret only for MTLS, and call `tls.load(p, secret)` on `ioDispatcher` (skip the IO hop for NONE). `Established.material` becomes `TlsMaterial?`. In the factory, set `sslConfig` only when `tls != null` and `keyManagerFactory` only when it isn't null. Set `webSocketConfig(MqttWebSocketConfig.builder().serverPath(path).handshakeTimeout(TIMEOUT_SECONDS, SECONDS).build())` for WebSocket. Extend the "Connected to" log line with transport and security (e.g. `ws`, `TLS`). `ScenarioRunner` uses `load(profile, null)`.
- [ ] **Step 4: Run** the same tests (PASS), then `./gradlew check`.
- [ ] **Step 5: Commit** `feat(mqtt): connect over TCP or WebSocket with no security, TLS or mTLS`.

### Task 5: Integration tests against HiveMQ CE

**Files:** Modify `src/test/kotlin/app/mqttdiscover/testing/HiveMqTlsBroker.kt`, `src/test/kotlin/app/mqttdiscover/mqtt/HiveMqConnectionIT.kt`.

**Interfaces:**
- Produces on `HiveMqTlsBroker`: `tlsOnlyPort` (container 8884, `tls-tcp-listener`, `client-authentication-mode` NONE), `wsPort` (8000, `websocket-listener`, path `/mqtt`), and `wssPort` (8443, `tls-websocket-listener`, path `/mqtt`, client auth OPTIONAL). Existing `port` (8883 REQUIRED) and `plainPort` (1883) stay unchanged. Add the new ports to `withExposedPorts` and to the `fixedPorts` bindings.

- [ ] **Step 1: Add the listeners and the failing ITs.** Each one connects through `factory.create(p, loader.load(p, null), …)`, subscribes `rt/#`, has `helperClient()` publish `rt/x` = `"hi"`, and receives it within 10 s:
  - `` `mqtt 5 over plain tcp` `` (NONE, `plainPort`)
  - `` `mqtt 5 over tls without client certificate` `` (TLS, `tlsOnlyPort`, CA file)
  - `` `mqtt 5 over websocket` `` (WebSocket("/mqtt"), NONE, `wsPort`)
  - `` `mqtt 5 over secure websocket with tls` `` and `` `… with mtls` `` (`wssPort`)
  - `` `mqtt 3 over websocket` `` (V3_1_1, `wsPort`)
  - `` `tls profile on the mtls-only listener is refused` ``: TLS against `port` (REQUIRED). The result is `ConnectResult.Failed`, with no fallback.
  - `` `wrong websocket path fails` ``: WebSocket("/nope"). The result is `ConnectResult.Failed` within the timeout.
- [ ] **Step 2: Run** `./gradlew integrationTest --tests '*HiveMqConnectionIT*'`. Expect the new cases to pass if Task 4 is right. If any fail, fix the production code, not the test. Quote failures in full.
- [ ] **Step 3: Run** the full `./gradlew integrationTest` (connection code changed).
- [ ] **Step 4: Commit** `test(mqtt): integration tests for plain, TLS and WebSocket connections`.

### Task 6: Dialog state

**Files:** Modify `src/main/kotlin/app/mqttdiscover/ui/profiles/ProfilesDialogState.kt`. Test `ProfilesDialogStateTest.kt`.

**Interfaces:**
- Produces on `ProfilesDialogState`: `fun setTransport(t: Transport)`, `fun setSecurity(s: SecurityMode)` (both apply the default-port rule). `save()` returns `profiles.map { it.normalized() }`. `newProfile()` keeps TCP + MTLS on 8883 with blank trust/identity as today.

- [ ] **Step 1: Failing tests**
  - New profile → `setSecurity(NONE)` → port 1883. `setTransport(WebSocket())` → 8080. `setSecurity(TLS)` → 8443.
  - Port set to 1884 → `setSecurity(NONE)` → still 1884.
  - mTLS profile with PEM paths → `setSecurity(NONE)` → `setSecurity(MTLS)`: identity unchanged in `selected`.
  - mTLS profile with valid paths → `setSecurity(NONE)` → `save()` returns that profile with `trust == null && identity == null`.
  - `fileChecks` for a NONE profile is empty, and for TLS it holds only `CA`.
  - Switching back to `Tcp` from `WebSocket("/x")` and then to WebSocket again restores `/x`. Remember the last path per profile in the state, or keep `Transport.WebSocket` — builder's choice, the test only pins the behavior.
- [ ] **Step 2: Run** `./gradlew test --tests '*ProfilesDialogStateTest*'` and expect FAIL.
- [ ] **Step 3: Implement.** `refreshChecks` honors the security mode.
- [ ] **Step 4: Run** and expect PASS. Then `./gradlew check`.
- [ ] **Step 5: Commit** `feat(ui): profile dialog state for transport and security`.

### Task 7: Dialog UI, connection bar and About

Waits for the user's go on the mockup (Task 1 Step 6).

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/profiles/ProfilesDialog.kt`, `src/main/kotlin/app/mqttdiscover/ui/connection/ConnectionBar.kt`, the About dialog under `ui/about/` (tag line)
- Test: `ProfilesDialogUiTest.kt`, `ConnectionBarUiTest.kt`, and add a `stateLabel` unit test if none exists

**Interfaces:**
- Consumes: Task 6 state API. Task 2 `isLocalHost`, `encrypted`.
- Produces: `fun securityLabel(p: EnvironmentProfile): String` (replaces `identityLabel` at the call site and keeps `identityLabel` for mTLS). `fun addressLabel(p: EnvironmentProfile): String` (`host:port` or `ws://host:port/path` / `wss://…`). `fun stateLabel(state: ConnectionState, profile: EnvironmentProfile?): Pair<Color, String>`.

- [ ] **Step 1: Failing tests**
  - `stateLabel(Connected, NONE @ "192.168.1.5")` == `Tokens.warn to "Connected (unencrypted)"`. `NONE @ "localhost"`, `NONE @ "[::1]"` and `TLS @ "192.168.1.5"` give `Tokens.ok to "Connected"`.
  - `securityLabel`: NONE → `No TLS`. TLS + `SystemStore` → `TLS · system trust`. TLS + `CaFile(/c/root.pem)` → `TLS · root.pem`. MTLS gives the unchanged `mTLS · …`.
  - `addressLabel`: Tcp → `h:1883`. WebSocket("/mqtt") with NONE → `ws://h:8080/mqtt`. With TLS → `wss://h:8443/mqtt`.
  - `ProfilesDialogUiTest`: selecting Security "None" hides the "Server trust" and "Client certificate (mTLS)" sections. "TLS" shows only "Server trust". Selecting Transport "WebSocket" shows a "Path" field holding `/mqtt`.
- [ ] **Step 2: Run** `./gradlew test --tests '*ProfilesDialogUiTest*' --tests '*ConnectionBar*'` and expect FAIL.
- [ ] **Step 3: Implement** to match the mockup. Render `p.trust ?: TrustConfig.CaFile(Path.of(""))` and the equivalent for identity, so a hidden or absent value shows as blank. Change the username legend to `(optional)` and its placeholder to "Leave empty if the broker needs no login". Change the About tag line.
- [ ] **Step 4: Run** the tests and expect PASS. Then the full `./gradlew check` and `./gradlew test` (count from `build/test-results/test/*.xml`; rerun the timing-sensitive `UiBridgeTest` before calling it a regression).
- [ ] **Step 5: Commit** `feat(ui): transport and security in the profile dialog; unencrypted remote connection shows orange`.

### Task 8: Final verification

- [ ] `./gradlew check`, `./gradlew test` and `./gradlew integrationTest` all green, with counts quoted.
- [ ] Master plan status entry for D22 updated to "Implemented" with the branch name. Commit `docs: mark D22 implemented`.
- [ ] Hand to the user: GUI check (localhost:1883 plain, WebSocket profile) and Windows run are theirs.
