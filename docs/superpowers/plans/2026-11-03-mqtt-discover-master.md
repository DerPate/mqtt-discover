# MQTT Discover — Master Plan

> **For agentic workers:** This document orchestrates five slice plans. Execute one slice plan at a time with superpowers:subagent-driven-development (recommended) or superpowers:executing-plans. Before starting a slice, read this document, the spec, and the slice plan. After finishing a slice, update the status board and decision log here.

**Goal:** Deliver the Kotlin/Compose Desktop MQTT Discover described in the spec, slice by slice. Each slice ends in a usable, tested build.

**Spec:** `mqtt-discover-design-spec.md`. Layout reference: `mockup/layout-mockup.html` (agreed, spec §14).

---

## 1. Status board

Update this table when a slice starts, finishes, or is blocked. "Done" means every task is checked off and the slice's exit gate passes.

| Slice | Plan | Delivers | Depends on | Status |
| --- | --- | --- | --- | --- |
| 1 | [slice-1-profiles-connection](2026-11-03-slice-1-profiles-connection.md) | Project skeleton, profiles dialog, mTLS (PEM + PFX), connection lifecycle, editable subscriptions | — | Implemented; manual exit checks open ([evidence](../../evidence/slice-1.md)) |
| 2 | [slice-2-topic-tree](2026-11-03-slice-2-topic-tree.md) | Ingress queue, state owner, topic index and counters, 250 ms UI bridge, virtualized tree, status strip | 1 | Implemented; real-environment capture open |
| 3 | [slice-3-inspect-publish](2026-11-03-slice-3-inspect-publish.md) | Bounded history, payload memory ledger, large-payload viewer, JSON formatting and search, publisher with MQTT 5 properties and retained clear | 2 | Exit gate: automated suite passed (docs/evidence/slice-3.md); manual Linux/Windows checks open for the user |
| 4 | [slice-4-hardening-release](2026-11-03-slice-4-hardening-release.md) | Latency/memory instrumentation, load harness, overload and isolation checks, logging, Linux/Windows distributables, repository wiki (OpenWiki), release gates | 3 | Implemented — release candidate; Linux gates measured ([release gates](../../evidence/release-gates.md)); Windows runs, O1/O2 and manual checks open for the user |
| 5 | [slice-5-diff-export](2026-11-03-slice-5-diff-export.md) | Optional text diff and JSON Lines export | 3 (4 recommended) | Implemented on `feat/slice-5-diff-export`; check and integration suites pass ([evidence](../../evidence/slice-5.md)); load run, wiki update and manual Linux/Windows checks open |
| 6 | [Everyday MQTT tools and simultaneous workspaces](2026-12-05-mqtt-everyday-features-and-workspaces-plan.md) | Five P1 workstreams and independently connected tabs | 1–5 | Implemented on `feat/everyday-workspaces` (tasks 1–16); check and integration suites pass; Windows load runs measured ([evidence](../../evidence/2026-12-05-workspaces/README.md)). Open: Linux and packaged-app runs, manual Linux/Windows checks. [Deferred items](2026-12-05-mqtt-follow-up-backlog.md) |

First usable release = slices 1–3. Release candidate = slices 1–4. Slice 5 is optional (spec §2, §9).

## 2. Iteration loop

For each slice:

1. **Start.** Set the slice to "In progress" here. Re-read the decision log; if a decision the slice depends on is still open, resolve it with the user first (column "Blocks").
2. **Execute** the slice plan task by task (TDD, commit per task). Tasks inside a slice are ordered; do not reorder across Interfaces dependencies.
3. **Review.** Run the whole-slice review (superpowers:requesting-code-review) against the spec sections listed in the slice's header.
4. **Exit gate.** Run the slice's exit-gate checks (last task of each plan). Record evidence (command output, screenshots, numbers) in `docs/evidence/slice-N.md`.
5. **Close.** Mark the slice "Done" here, move any newly found work into the next slice's plan or the backlog below, and add any decisions made to the decision log.
6. **UI changes.** Any visible change that is not in `mockup/layout-mockup.html` or spec §14 is agreed with the user before implementation (update the mockup first, then the spec).

If a task uncovers a spec contradiction or a library limitation, stop that task, add an entry to the decision log with "Open", and ask the user. Do not work around it silently.

## 3. Architecture summary

One Gradle project, one desktop process (spec §6, §16). Data flows one way:

```
HiveMQ callback ──► IngressQueue ──► StateOwner (single thread) ──► UiBridge tick (250 ms) ──► Compose UI
                                        │                                   ▲
                                        └── immutable MessageRecord ──► PayloadJobs (workers) ──┘ (generation/revision checked)
Compose UI ──► commands (Connect, SetSubscriptions, Select…, SendPublish) ──► ConnectionManager / StateOwner / PublishService
```

Threading (agreed: coroutines and virtual threads are allowed in this project):

| Context | Implementation |
| --- | --- |
| MQTT callback | HiveMQ client threads; only `IngressQueue.offer` |
| State owner | One coroutine on a dedicated single thread (`newSingleThreadContext("state-owner")`); all `TopicIndex`, `HistoryStore`, `PayloadLedger` mutation happens here |
| UI bridge tick | Runs on the state-owner context, so snapshots never race mutation |
| Payload workers | `Dispatchers.Default.limitedParallelism(2)`, cancellable `Job`s |
| Blocking I/O (profiles, certificates, export) | `Dispatchers.IO` |
| UI | `Dispatchers.Main` (Swing EDT via `kotlinx-coroutines-swing`); collects `StateFlow<UiRevision>` |

## 4. Shared contracts

Every slice uses these names. A slice that needs to change one updates this section in the same commit.

**Root package:** `app.mqttdiscover`

| Package | Owns | First slice |
| --- | --- | --- |
| `app.mqttdiscover` | `Main.kt`, `AppGraph` (manual wiring, no DI framework) | 1 |
| `.core` | `Generation`, `MqttVersion`, `Qos`, `ByteSource`, `Payload`, `UserProperty`, `PayloadFormat`, `PublishProperties`, `MessageRecord`, `SubscriptionSpec`, `TopicNames`, `RuntimeLimits` | 1 |
| `.profiles` | `EnvironmentProfile`, `TrustConfig`, `IdentityReference`, `ProfilesDocument`, `ProfileStore`, `ConfigLocation` | 1 |
| `.tls` | `TlsMaterialLoader`, `TlsMaterial`, `FileCheck`, `TlsError` | 1 |
| `.mqtt` | `MqttConnection`, `HiveMq5Connection`, `HiveMq3Connection`, `ConnectionManager`, `ConnectionState`, `SubscriptionManager`, `SubscriptionState` | 1 |
| `.runtime` | `IngressQueue`, `TopicIndex`, `TopicNode`, `StateOwner`, `UiBridge`, `UiRevision`, `RowSummary`, `HistoryStore`, `PayloadLedger` | 2, 3 |
| `.payload` | `RowIndex`, `JsonStreamFormatter`, `PayloadSearch`, `PayloadJobs` | 3 |
| `.publisher` | `PublisherDraft`, `DraftValidator`, `DraftFactory`, `PublishService`, `PublishOperation` | 3 |
| `.diag` | `Metrics`, `LatencyRecorder`, `ProcessMemory`, `Logging` | 2, 4 |
| `.ui` | `theme/`, `connection/`, `subscriptions/`, `profiles/`, `tree/`, `inspect/`, `publish/`, `status/` | 1–3 |
| `.compare`, `.export` | Optional features | 5 |

Core types (defined in slice 1, task 2; signatures are binding):

```kotlin
@JvmInline value class Generation(val value: Long)
enum class MqttVersion { V5, V3_1_1 }
enum class Qos(val code: Int) { AT_MOST_ONCE(0), AT_LEAST_ONCE(1), EXACTLY_ONCE(2) }
interface ByteSource { val size: Int; fun byteAt(i: Int): Byte; fun copyRange(from: Int, to: Int): ByteArray }
class Payload private constructor(private val bytes: ByteArray) : ByteSource {   // immutable; never exposes its array
    val size: Int
    fun copyBytes(): ByteArray
    fun copyRange(from: Int, to: Int): ByteArray
    fun byteAt(index: Int): Byte
    companion object { fun takeOwnership(bytes: ByteArray): Payload; fun utf8(text: String): Payload; val EMPTY: Payload }
}
data class UserProperty(val name: String, val value: String)
enum class PayloadFormat { UNSPECIFIED, UTF_8 }
data class PublishProperties(
    val contentType: String? = null,
    val payloadFormat: PayloadFormat? = null,          // null = omitted
    val messageExpirySeconds: Long? = null,            // null = no expiry; 0 = immediate
    val responseTopic: String? = null,
    val correlationData: Payload? = null,
    val userProperties: List<UserProperty> = emptyList(),
)
data class MessageRecord(
    val receiveId: Long, val generation: Generation, val topic: String,
    val receivedAt: java.time.Instant, val receivedNanos: Long,
    val payload: Payload?,                              // null = payload not retained (rejected)
    val payloadSize: Int, val qos: Qos, val retain: Boolean,
    val properties: PublishProperties?,                 // null on MQTT 3.1.1
)
data class SubscriptionSpec(val filter: String, val qos: Qos)
data class RuntimeLimits(/* defaults in §5 */)
```

## 5. Pinned values

Copied from the spec or decided here; `RuntimeLimits` holds the configurable ones with these defaults.

| Value | Default | Source |
| --- | --- | --- |
| UI flush interval | 250 ms, configurable, max 1,000 ms | §6 |
| Max payload accepted | 26,214,400 bytes (25 MiB) | §3 |
| Payload edit limit | 1,000,000 bytes | §2, §5 |
| Formatting budget | 16,000,000 bytes | §5 (agreed mockup) |
| Viewer wrap | 100 characters per row, on UTF-8 code-point boundaries | §5 |
| Shared payload storage budget | 512 MiB (536,870,912 bytes) | §6 |
| Ingress queue budget | 128 MiB (134,217,728 bytes) and 200,000 envelopes | §6 (count decided here) |
| History count cap | 100,000 records (global) | decided here, tunable in slice 4 |
| Topology limit | 100,000 exact topics | decided here, tunable in slice 4 |
| Structural topic budget | 67,108,864 bytes (64 MiB) of estimated nodes and path strings, `topologyBudgetBytes` | D25, 2026-11-08; estimator checked against heap: 100k cardinality topics 33.8 MB measured |
| Tree preview | first 2,048 bytes decoded, 140 characters shown | decided here |
| Max heap | `-Xmx2g` | §6 |
| Process memory ceiling | 4,000,000,000 resident bytes | §6 |
| Normal workload | 250 topics, 500 msg/s | §3 |
| Burst workload | ≥ 2,000 callback deliveries/s, 20,000 retained topics | §3, §17 |
| Interaction target | p95 < 100 ms, no stall > 250 ms | §17 |

## 6. Decision log

| # | Decision | Status | Blocks |
| --- | --- | --- | --- |
| D1 | Coroutines and virtual threads are allowed (non-production Kotlin code) | Agreed 2026-11-03 | — |
| D2 | Internal brokers run HiveMQ; integration tests use the `hivemq/hivemq-ce` Testcontainers image | Agreed 2026-11-03 | — |
| D3 | PEM parsing via BouncyCastle `bcpkix` (PKCS#8, PKCS#1, SEC1, encrypted PEM). Closes spec §10 PEM item | Agreed 2026-11-03 | — |
| D4 | Large payloads view-only above 1 MB; pure-Compose viewer, no JavaFX/Swing text component | Agreed 2026-11-03 | — |
| D5 | Layout and profile dialog per `mockup/layout-mockup.html` / spec §14 | Agreed 2026-11-03 | — |
| D6 | UI theme: Compose Material 3 with a custom dark color scheme built from the mockup tokens; Inter + JetBrains Mono bundled as resources. (Alternative: JetBrains Jewel standalone.) | Adopted (slice 1) | Slice 1 task 1 |
| D7 | Clean start on every connect (MQTT 5 `cleanStart=true`, session expiry 0; MQTT 3.1.1 clean session); desired subscriptions are re-sent after each connect, session-present is ignored | Adopted (slice 1) | Slice 1 task 6 |
| D8 | Own reconnect loop (exponential backoff 1 s → 30 s, max 10 attempts, cancellable) instead of HiveMQ automatic reconnect | Adopted (slice 1) | Slice 1 task 6 |
| D9 | JSON: Jackson (`jackson-core` streaming for payloads, `jackson-module-kotlin` for profiles) | Adopted (slice 1) | Slice 1 task 3 |
| D10 | Logging: JBoss Logging API + JBoss LogManager rotating file handler (global CLAUDE.md rule); `mqtt-discover.log`, 10 MB × 5, in `ConfigLocation.logDirectory()`; unwritable directory → app runs without a file log and the status strip warns. Providers are pinned, not probed (2026-11-04): `main` sets `org.jboss.logging.provider=jboss` (and the JUL manager if the launcher did not), the file handler sits on the LogManager root context, and `slf4j-jboss-logmanager` routes the libraries' slf4j logging (HiveMQ client/Netty, OSHI) into the same log instead of slf4j's NOP fallback | Adopted (slice 4 task 6; provider pinning in backlog cleanup) | Slice 4 task 6 |
| D11 | Resident memory via OSHI `OSProcess.residentSetSize` (Linux, Windows); replaces the hand-written psapi binding. OSHI 7.7.3 names the getter `getResidentMemory()` | Adopted (slice 3 task 0); Windows check open for the user: `./gradlew test --tests '*ProcessMemoryTest*'` on Windows | Slice 2 task 7 |
| D12 | Release artifact: Compose `createDistributable` app directory with bundled runtime per OS, shipped as one archive per OS (`appDirArchive`, D17); installer formats stay open (spec §16) | Proposed; supported by D16 | Slice 4 task 7 |
| D13 | Payload Format Indicator "omitted vs 0": verify the HiveMQ client can send/receive both; if not, report to the user before changing the editor | Verified 2026-11-04 (slice 3 task 11: omitted → absent, 0 → UNSPECIFIED, 1 → UTF-8 arrive distinctly on HiveMQ CE 2026.5; editor keeps three choices) | — |
| D14 | QoS 2 feedback: HiveMQ client 1.4.1 completes a QoS 2 publish when PUBREC arrives (internal `QOS_2_COMPLETE_RESULT` is a compile-time `false`), so the outcome reads "PUBREC Success (0x00)" instead of the planned "PUBREC/PUBCOMP Success (0x00)"; also, brokers answer "No matching subscribers (0x10)" (a success code) and that is shown as is | Adopted in slice 3 task 11; user confirmation open | Slice 3 exit gate |
| D15 | App JVM settings: `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError`; generational ZGC by user decision 2026-11-04 (prefer modern collectors; ZGC uncommits idle heap, so a long-open client gives memory back), replacing the plan's G1 default. `SoftMaxHeapSize=1g` makes ZGC collect early enough that Skia native objects behind text layouts are released while scrolling large payloads; `TrimNativeHeapInterval` (Linux) returns freed native memory to the OS — without both, scrolling a 25 MB JSON payload left RSS at 3.2 GB (docs/evidence/memory.md); one list `appJvmArgs` in `build.gradle.kts` feeds `run`, the distributables and the load runner. Since 2026-11-07 also `--enable-native-access=ALL-UNNAMED` (Skiko and JNA load native libraries; JDK 25 warned for each), and Windows builds leave out `TrimNativeHeapInterval` (not supported there; the JVM printed a warning) | Adopted (slice 4 task 5); evidence in `docs/evidence/memory.md` | Slice 4 task 7 |
| D16 | Packaging route per platform (backlog packaging exploration, evidence in `docs/evidence/packaging.md`): **Linux generic** ships an **AppImage** (`./gradlew appImage`, single 91 MB file wrapping the Compose app directory with its bundled runtime; pinned type-2 runtime, host `mksquashfs`), with the app-directory tar.gz (`appDirArchive`) as the unpack-and-run alternative. **Arch Linux** gets a native package (`packaging/arch/PKGBUILD`, system `java-runtime>=25`, launcher generated from `appJvmArgs`). **Windows** ships the Compose app directory (zip) and an MSI (`packageMsi`; the Compose plugin brings WiX 3.11, nothing to install). Rejected: plain jpackage (47 MB smaller on disk, 14 MB larger download, no faster, re-implements Skiko extraction) and the ProGuard build (1,102 unresolved references). DEB/RPM: jpackage on the app directory (`./gradlew linuxPackages`; bundled runtime under `/opt/mqtt-discover`, jpackage templates in `packaging/linux/jpackage/` for the dependencies jpackage cannot detect on the CI image), built by the OneDev Release job; installed and removed in plain Debian 13 and Fedora 43 containers 2026-11-08. Icon is a placeholder | Proposed 2026-11-04 — user confirmation, the Windows run and a real icon open. Decided 2026-11-05 (user): Arch packages never bundle a Java runtime; they depend on the system one (spec §9, §16). Decided 2026-11-07 (user): the MSI installs per user (no administrator rights), vendor "MQTT Discover", fixed `upgradeUuid`; Windows run done 2026-11-07 (packaging.md). MSI install, upgrade and uninstall checked 2026-11-07. Decided 2026-11-08 (user): DEB and RPM bundle the Java runtime (Compose/jpackage, less work than a system-Java package like Arch); no fat jar or Maven artifact, the README links the downloads page with every release artifact instead. Open: code signing, real icon | — |
| D17 | Versioning and release artifacts (`docs/release/README.md`): one version source (`gradle.properties`), Semantic Versioning 2.0.0 (`MAJOR.MINOR.PATCH[-PRE][+BUILD]`, user decision 2026-11-05) checked by the build; installers (MSI, DEB) get only the numeric core and the build enforces the MSI limits on it, every build records version, commit (`-dirty` aware) and HiveMQ client version in `build-info.properties` (`BuildInfo`, diagnostics report); release = annotated tag `vX.Y.Z` on a gated commit; per-OS artifact `build/release/mqtt-discover-X.Y.Z-<os>-<arch>.{tar.gz,zip}` from `appDirArchive`, Arch package versioned `X.Y.Z.rN.gHASH` (pre-release `1.2.0-rc.1` → `1.2.0rc.1`, sorted before `1.2.0`). Before this the version was set in three places and every report said `appVersion: null` | Partly decided 2026-11-05: Semantic Versioning (user), version shown in an About dialog (user, mockup pending); tag scheme and publish location still open | — |
| D18 | Product renamed from "MQTT Explorer" to **MQTT Discover** (`mqtt-discover`, package `app.mqttdiscover`, config `~/.config/mqtt-discover`, log `mqtt-discover.log`, system properties `mqttdiscover.*`, all artifacts). On first start the app copies `mqtt-explorer/profiles.json` once if no `mqtt-discover/profiles.json` exists; the old file is left as is. Evidence and finished slice plans written before the rename keep the old name, as the runs used it | Agreed 2026-11-04 | — |
| D19 | About dialog and third-party licenses window (spec §14, mockup): ⓘ in the connection bar; version, commit and commit date, runtime, folders with Open folder, short license list, Copy as text; full list generated by the `app.cash.licensee` Gradle plugin from the runtime classpath (report only, `ViolationAction.IGNORE`: no license policy gates the build) into `app/mqttdiscover/third-party-licenses.json` | Decided 2026-11-05 (user: mockup, commit date instead of build date, short list plus a full list in a second window) | — |
| D20 | Code quality tooling (`CODING_STANDARDS.md`): Spotless with ktlint 1.8 (`intellij_idea` style, 140 columns, rules in `.editorconfig`); detekt 2.0 (alpha; 1.23 rejects JVM target 25) on default rules tuned in `config/detekt/detekt.yml` (MaxLineLength off as ktlint owns it; composables exempt from FunctionNaming and LongMethod; guard clauses exempt from ReturnCount; MatchingDeclarationName off; MagicNumber at defaults, which already ignore `12.dp`) with the 88 existing findings in `detekt-baseline.xml`; both run in `check`. One formatting commit, listed in `.git-blame-ignore-revs` | Decided 2026-11-05 (user: ktlint IntelliJ style, 140 columns, tune rules then baseline; MagicNumber exemption for composables dropped after review, it hid only 5 numbers) | — |
| D21 | Project license: BSD 3-Clause (`LICENSE`, copyright Dominik Breu); Arch package declares `BSD-3-Clause` and installs the file to `/usr/share/licenses/mqtt-discover/`; the app directory archive and the AppImage carry it as `mqtt-discover/LICENSE`. The DEB and RPM carry it too (jpackage `--license-file`, 2026-11-08). Not yet in the MSI (`licenseFile`) or the About dialog | Decided 2026-11-05 (user) | — |
| D22 | Profile transport and security: each profile picks TCP or WebSocket (server path, default `/mqtt`) and None / TLS (server certificate and host name verified, no client certificate) / mTLS. Trust applies to TLS and mTLS, identity to mTLS only; no fallback between modes or transports. Default ports 1883 / 8883 / 8080 / 8443, a typed port is kept. `profiles.json` schemaVersion 2; version-1 files read as TCP + mTLS. An unencrypted connection to a host other than localhost / 127.x / ::1 shows "Connected (unencrypted)" in amber (`Tokens.warn`). WebSocket needs the `com.hivemq:hivemq-mqtt-client-websocket` platform (adds `netty-codec-http`); without it the HiveMQ client never completes a WebSocket connect, so only our connect timeout ends it. Design: `docs/superpowers/specs/2026-11-05-profile-transport-security-design.md`, plan: `2026-11-05-profile-transport-security.md` | Decided 2026-11-05 (user); merged to `main` 2026-11-05 | — |
| D23 | A WebSocket handshake answered with plain HTTP (Netty `WebSocketClientHandshakeException`, matched by class name because Netty is only on the runtime classpath) maps to `ConnectError.WebSocketRejected`: "The server at <host>:<port> answered HTTP <status> instead of opening a WebSocket. Check the port and path." Found when `ws://localhost:8083/mqtt` hit Kafka Connect instead of EMQX and showed only "Invalid handshake response getStatus: 404 Not Found". | Decided 2026-11-05 (user); merged to `main` 2026-11-06 | — |
| D24 | MQTT 5 properties count toward the existing 512 MiB shared storage budget and the ingress byte estimate; shared property objects count once across holders. A record whose properties cannot fit keeps topic/time/QoS/size/outcome metadata with an explicit "not retained" state; the inspector says "MQTT 5 properties were not retained because of the memory limit." and Copy to publisher is disabled for it. No truncation of User Properties or Correlation Data. Design gate A of `docs/superpowers/specs/2026-11-07-review-remediation-design.md` | Decided 2026-11-08 (user) | — |
| D25 | Structural topic budget `topologyBudgetBytes` = 67,108,864 (64 MiB) next to the 100,000 exact-topic cap. New topic paths are preflighted with a conservative byte estimate; a topic that does not fit is untracked with no partial nodes. Tree marker: "Topic capacity reached: N deliveries to new topics are not shown." No pruning; O3 stays open. Gate B | Decided 2026-11-08 (user) | — |
| D26 | A Text draft edit or paste that would exceed 1,000,000 UTF-8 bytes is rejected without truncation; the previous draft and revision stay, and the field says "Payload editing is limited to 1,000,000 UTF-8 bytes." Gate C | Decided 2026-11-08 (user) | — |
| D27 | Subscription edit unsubscribes first. A refused or failed unsubscribe keeps the old filter effective and visible with the failure reason (existing failed-row style) and the replacement is not subscribed; a refused remove keeps the row. Successful unsubscribe then failed subscribe shows the replacement as failed. Gate D | Decided 2026-11-08 (user) | — |
| D28 | Tree multi-select with context menu **Clear retained…** / **Copy latest message**; cascade to locally known descendant topics; frozen scope with environment, generation and connection instance captured together; one confirmation; own window of 8 outstanding, one batch at a time; Stop; Retry the rest; result wording describes the publish, not broker state; copy format `## topic` + payload with placeholders and a 64 MB cap. Design: `docs/superpowers/specs/2026-11-12-tree-multi-select-actions-design.md`, plan: `2026-11-12-tree-multi-select-actions.md` | Decided 2026-11-12 (user; mockup approved) | — |
| D29 | Public website at `mqtt-discover.dominikbreu.dev`; the user will configure the domain once ready. Custom Astro homepage/downloads/release pages matching the approved preview; Starlight supplies Markdown guides, navigation and local search instead of custom documentation infrastructure, following user steering. Shared wordmark pairs the existing app signal icon with the text (user follow-up, 2026-11-14); replacement app-icon design remains open. Main pages and Starlight guides share one persistent header geometry to prevent navigation jumps (user-reported fix, 2026-11-14). Manual deployment script adapted from the author's pages uses the dedicated `mqttdiscover` folder (`/var/www/mqttdiscover` by default); script preparation only, no upload requested. Follow-up (user, 2026-11-28): the script carries no built-in host; the destination comes from `--host`/`--dir`, else `DEPLOY_HOST`/`DEPLOY_DIR`, else the git-ignored `site/deploy.env` (`deploy.env.example` committed), and a `root@` destination is refused without `--allow-root`. Design: `docs/superpowers/specs/2026-11-14-website-design.md`. Files remain on OneDev; release-policy decisions are unchanged. Follow-up: same CookieConsent interface and consent-gated GA4 Google tag `G-N4J5QGY48M` as ArchLens/dominikbreu.dev, with a footer preferences control; no Google requests before analytics acceptance | Decided 2026-11-14 (user: domain, preview/scope approval, reuse Astro documentation support, integrate existing logo, deployment-script adaptation and folder) | — |
| D30 | Windows window branding: use the existing app icon for the runtime window/taskbar and Windows installer/shortcuts; request a native dark title bar using the existing background, text and border tokens. Unsupported native styling falls back to the platform title bar; other platforms retain their native window styling. This reuses the current icon; a replacement icon design remains open | Decided 2026-11-28 (user: commit and push the existing Windows title-bar/icon changes) | — |
| D31 | Hosting and CI: OneDev (`git.dominikbreu.dev`) stays the primary repository and CI; GitHub (`DerPate/mqtt-discover`, personal account) is a read-only mirror. OneDev's "GitHub mirror" job pushes `main` without force; the Release job pushes the `v*` tag after the Linux artifacts are built and attaches them to the GitHub release (`packaging/ci/github-mirror.sh`, `github-release.sh`, job secret `github-mirror-token`: fine-grained token, this repository only, Contents and Workflows read/write). Windows artifacts (app directory zip, MSI, `SHA256SUMS-windows`) are built for the tag by `.github/workflows/release-windows.yml` on a GitHub-hosted Windows runner (free for public repositories; a cloud Windows VM agent was compared and not chosen) and attached to the same release; they are not on the OneDev downloads page. History was rewritten to the personal author address before the first push (`docs/evidence/history-rewrite-2026-11-24.md`) | Decided 2026-11-24 (user) | — |
| D32 | Website downloads stay current: the OneDev Release job regenerates `site/src/data/release.json` (`site/scripts/release-data.mjs`) and deploys the website on every `v*` tag. Linux links point to that run's files in the OneDev downloads directory; Windows files stay on the GitHub release of the tag and are linked, never copied, and are listed only once the Windows workflow has attached the ZIP, the MSI and `SHA256SUMS-windows` (the step waits up to 20 minutes, reading the public GitHub API without a token, else the page keeps the build-from-source route). GitHub gets no access to the user's server: no SSH key or deploy credential in GitHub secrets or workflows, because one compromised npm package on a GitHub runner could reach the server. On OneDev, the step that runs npm holds no secret; a separate step runs only `site/deploy.sh --no-build` (rsync) with the job secrets `website-deploy-key`, `website-deploy-known-hosts` and `website-deploy-host`, and the server limits that key to rsync into the site folder (`rrsync`, a deploy user that can write only `/var/www/mqttdiscover`). The Release job now refuses to run without a `v*` tag (a hand-started run had published untagged downloads and failed at the GitHub release, 2026-11-28), and, since the same day, with a tag that does not match `version=` in `gradle.properties` (`packaging/ci/release-tag.sh`; tag `v0.1.1` was pushed on a `version=0.1.0` commit, its files were named 0.1.0 and the website step waited 20 minutes for 0.1.1 files). The website step checks the Linux files before it waits and logs each poll. Supersedes the manual download snapshot of D29 and the "automatic website updates are follow-up work" boundary of the website design spec | Decided 2026-11-28 (user: Windows stays on GitHub, linked not copied; no server credentials on GitHub; OneDev deploys with a key limited on the server) | — |
| D33 | Slice 5 diff and export: Inspect gets a third view **Changes** (unified diff, JSON formatted first) comparing the shown message with its predecessor by default; "Compare with…" on a history entry sets a **base** held in a fixed slot above the history list (survives eviction; no consumer pause). Diff engine `io.github.java-diff-utils:java-diff-utils:4.18` with the plan's input budgets plus an 8 MiB output cap (JGit histogram, Kotlin ports, diff-match-patch and an own Myers checked and not chosen). Export scopes: topic (Inspect header) and subtree (tree context menu), no "all history". Modes: "For scripts" (plain JSON Lines, every line `kind: "message"`) and "For sharing (Jira)" (one `kind: "header"` line first with app version, profile, broker host:port, transport/security, MQTT version, filters, scope, counts, time range and session gap counters); never passwords, certificate/key paths or the client ID. Export dialog agreed 2026-11-28 in the mockup: “Export…” in the Inspect header, “Export messages…” (leaf) or “Export subtree…” in the tree menu, mode cards, “Save to file…” (user: not “Choose file…”), progress and result in the status strip. Design: `docs/superpowers/specs/2026-11-28-slice-5-diff-export-design.md` | Decided 2026-11-28 (user: Changes view and base slot approved in mockup, unified layout, no pause, topic/subtree scope, Jira header, client ID left out, java-diff-utils) | — |
| D38 | HiDPI on Linux: GNOME's XWayland native scaling (GNOME 51, 4K at 1.25 + 1080p) gives X11 clients physical pixels and announces the scale only as `Xft.dpi` (192); OpenJDK 25's X11 toolkit reads only `GDK_SCALE`/GSettings and rendered at 1×, which the compositor then shrank. At startup, before AWT, `DisplayScale` runs `xrdb -query` on Linux and sets `sun.java2d.uiScale` to `Xft.dpi / 96` (whole factors, as X11 truncates; only when ≥ 2) unless `GDK_SCALE` or `sun.java2d.uiScale` is already set. xrdb is a package dependency: Arch `xorg-xrdb`, DEB `x11-xserver-utils`, RPM `/usr/bin/xrdb`; without it (AppImage, app directory) nothing changes | Decided 2026-12-07 (user: fix in the app) | `DisplayScaleTest` |
| D39 | Profiles dialog in tabs: the settings of the selected profile are split into **General** (connection, username), **Security** (mode, server trust, client certificate), **Subscriptions** and **Advanced** (connection settings, Last Will), instead of one long scrolling form. The dialog keeps a fixed height; only Advanced with an enabled Last Will may scroll. Will fields are hidden until the Will is enabled. When Save fails, the tab holding the field opens and its label shows a red dot. The profile list buttons sit in an even grid (New / Duplicate / Delete, then Import… / Export…); the active profile is a dot after its name, and long names and hosts are cut with an ellipsis | Decided 2026-12-07 (user; mockup approved the same day) | `ProfilesDialogUiTest`, `ProfilesDialogStateTest` |
| D40 | Pinned message: **Back to latest** in the pinned banner is the one way back to live messages, styled in the banner's amber (transparent, amber outline and text). The **Follow latest** link under the history column did the same thing, was greyed out whenever nothing was pinned and is removed with its footer row | Decided 2026-12-07 (user; mockup approved the same day) | `InspectPaneUiTest` |
| D41 | Readable Jira export: "For sharing (Jira)" offers **Readable (Markdown)** (default) · **Technical (JSON Lines)**, disabled while "For scripts" is selected. Markdown: summary table (app version, environment, broker, transport/security, MQTT version, subscriptions, scope, count, time range, export time, missing messages), one section per message oldest first, JSON pretty-printed up to 1 MiB, binary payloads not shown, payloads over 10 KB shortened at a line boundary, same privacy rules as D33; file name ends in `.md`. Design: `docs/superpowers/specs/2026-12-12-markdown-jira-export-design.md` | Decided 2026-12-12 (user; mockup approved the same day) | `ExportMarkdownTest`, `JsonLinesExporterTest`, `ExportDialogUiTest` |
| D42 | Release update hint: at startup the app reads `https://mqtt-discover.dominikbreu.dev/release.json` (written by the release job next to the downloads data, D32) on a background thread with a 5 s timeout, at most once in 24 hours across restarts (last attempt time in `update-check.txt` in the config directory; failed attempts count). A newer final release (SemVer precedence; previews ignored) shows **Update available · vX.Y.Z** in the status strip before the activity indicator, or **Security update · vX.Y.Z** when the release note sets `security: true`; clicking opens the downloads page; when no browser starts, a notice at the right end of the status strip shows the downloads link, clickable and selectable for copying, until dismissed. No telemetry, no failure message, no automatic download, one check per process for all workspaces. Design: `docs/superpowers/specs/2026-12-12-release-update-hint-design.md` | Decided 2026-12-12 (user; design spec and plan; amber security label and the link notice when no browser starts confirmed the same day) | `ReleaseUpdateServiceTest`, `StatusStripUiTest`, `site/tests/release-data.test.mjs` |
| D43 | The OneDev Release job no longer runs the Gradle unit tests: the CI job runs them on every branch update, so a tag is cut from a tested commit; rerunning them on the shared agent failed the v0.3.0 Release job (and earlier ones) on timing-sensitive tests. The site's `npm test` stays in the website step, since no other job runs it, and the Windows workflow on GitHub keeps its `test` run, the only automated Windows test run. Tag only commits whose CI run passed | Decided 2026-12-12 (user) | `.onedev-buildspec.yml` Release job |
| D44 | Compact layout for small screens ([design](../specs/2026-12-15-compact-layout-design.md)): target 1366×768 (≈1366×700 dp content), minimum window 960×600 dp. A value is shown whole or not at all, and hidden things are named. Tree columns drop by pane width (preview <560, Topics <420, Messages <350 dp; row tooltip keeps the values), and the tree folds to a rail. Inspect below 760 dp: secondary actions go into More ▾, history narrows to two-line entries and folds (folded by default below 560 dp), and metadata starts as one line on short windows. The gutter fits its digits. Status counters drop by rank behind "+N more"; rate, ingress loss and any warning always stay; the release update hint (D42) keeps its place and is shown whole, so counters go first (replaces D42's "first thing to shorten", which cut it to "Upda…" at 1366 dp). Dialogs clamp to the screen. After the branch review (agreed by the user 2026-12-15): in a narrow tree the search field keeps its line and the counts wrap below it; tree count columns grow to fit the totals; a notice keeps up to 280 dp before counters stop giving way, with the full text on hover; when even warnings don't fit, the export or batch result moves into +N more; the top bar's address gives way before the connection state | Decided 2026-12-15 (user; mockup approved the same day) | — |
| D45 | First start and feature tour: while no profile is saved, the window below the connection bar shows a welcome card with **Create a profile** (opens Edit profiles… on a new profile) and **Take the tour**, plus **Import profiles…**. The tour has seven steps (workspace tabs, connection bar, subscriptions, topic tree, Inspect, Publish, status strip), each a spotlight on the region with a card (step N of 7, Back, Next, Skip tour; Esc skips, arrow keys move). From the welcome card it runs on a temporary workspace filled with built-in sample topics that never connects and closes when the tour ends, which returns to the welcome card or, from the last step's **Create a profile**, opens the profile dialog. **Take the tour** in About runs it on the current workspace. Nothing is stored. Not a wizard: profile setup stays the single dialog (spec §14). Library: Reveal (`com.svenjacobs.reveal`, MIT; 5.2.3 builds against CMP 1.12.2 and Kotlin 2.4.21), kept only if a headless UI test shows it working on desktop; otherwise ShowcaseLayoutCompose or an own overlay | Decided 2026-12-15 (user; mockup approved the same day) | — |
| D47 | Tree columns ([design](../specs/2026-12-16-tree-columns-design.md)): a grip on the Topic header sets the Topic width (at least 100 dp; double-click for automatic) and the payload preview takes the rest. **Columns ▾** (search line, and right-click on the column header) switches Topics, Messages, Last and the preview on or off; Topic stays. Payload, then Topics, then Messages give way when they don't fit next to the Topic column (its width, or 170 dp when automatic; the preview needs 120 dp), which replaces D44's fixed 560/420/350 dp pane widths. "Hidden: …" names switched-off columns with "(off)" and opens the menu. "Keep this layout after restart" in the menu, off by default, saves columns and width per profile in the profiles document (`treeLayouts`, not in the profile, no schema bump); otherwise the layout lasts for the session. An app settings page is left for later (backlog). D46 is the MSI upgrade fix on `fix/msi-upgrade-dir` | Decided 2026-12-16 (user; mockup approved the same day) | — |
| O1 | Typical payload distribution and retained-burst duration/cardinality (spec §10) | Open — user input | Slice 4 exit gate |
| O2 | Benchmark machines, supported Linux distributions and Windows versions | Open — user input | Slice 4 exit gate |
| O3 | Final memory split and topology pruning behavior, from measurements | Topology: **provisional** (slice 4 task 3, user confirmation open) — keep the slice 2 policy: at the topology limit new topics are not added, their deliveries count as untracked, and the tree header says "Topic limit reached: N deliveries to new topics are not shown." No pruning. Evidence: cardinality run 2026-11-04 (130,000 deliveries, 100,000 topics, 29,997 untracked, no ingress loss, peak RSS 730 MB). Ingress-loss marker copy in the tree header: "Counts incomplete since HH:MM:SS: N messages were dropped before processing.", reset by Clear workspace and environment switch. Memory split: **decided** (D15, measured in docs/evidence/memory.md) — heap `-Xmx2g` with a 1 GB soft target (payload budget 512 MiB, ingress 128 MiB), direct 512 MiB, native the rest; peak RSS 1.29 GB in the 30-min soak, 2.6 GB while hand-scrolling a 25 MB JSON payload | Slice 4 exit gate |

### December 2026 extension in progress

The branch follows the [everyday features design](../specs/2026-12-05-mqtt-everyday-features-and-workspaces-design.md). The following entries distinguish implementation targets from shipped behavior. Existing profiles must continue to connect with their previous defaults.

| ID | Target | Verification before release |
| --- | --- | --- |
| D34 | Lift the single-environment restriction with a workspace per open profile. Each owns its connection, state owner, tree, history, and draft. Hold the broker/client-ID reservation through recovery. Enforce existing memory limits across the whole application. | Independent traffic and teardown, background-tab isolation, conflicting client IDs, and measured combined load. |
| D35 | Extend D7/D8 with opt-in session and recovery settings. Preserve the existing clean, expiring-immediately behavior and reconnect defaults for old profiles. Reconcile desired subscriptions against the session actually reported by CONNACK. | MQTT 3.1.1 and MQTT 5 broker cases, clean and resumed connections, absent sessions and rejected subscription changes. |
| D36 | Add observed-topic search, explicit message reuse, byte-preserving payload formats and raw files, opt-in Will, and selected-profile transfer. D14 continues to govern send feedback, including recalled attempts. | Workstream-specific tests and the release gates in the implementation plan. |
| D37 | Saved messages belong to their profile: deleting the profile deletes its saved messages, without a separate prompt (user, 2026-12-05). Replacing a profile by import keeps its ID and its messages. | `ProfilesEditingTest`. |

The layouts of `mockup/layout-mockup.html` for this extension were approved by the user on 2026-12-05.

## 7. Requirement traceability

| Requirement (spec §13) | Slice / task |
| --- | --- |
| FR-01 profiles, one active connection | 1 / 3, 6, 8 |
| FR-02 mTLS PEM or PFX, broker identity validation | 1 / 4, 5 |
| FR-03 add/edit/remove filters and QoS | 1 / 7, 8 |
| FR-04 expand/collapse, aggregate counters | 2 / 2, 6 |
| FR-05 preview only from exact topic | 2 / 2, 5 |
| FR-06 JSON/text inspection up to 25 MB | 3 / 3, 4, 5, 7 |
| FR-07 bounded session-only history, visible eviction | 3 / 1, 2 |
| FR-08 copy/edit/publish with QoS/retain | 3 / 8, 9, 10, 12 |
| FR-09 MQTT 5 properties | 3 / 8, 10, 11, 12 |
| FR-10 zero-byte publish, retained clear | 3 / 9, 10, 11 |
| FR-11 compare | 5 / 1, 2 |
| FR-12 export | 5 / 3, 4 |
| FR-13 tree multi-select actions (D28) | plan 2026-11-12-tree-multi-select-actions / 3–8 |
| NFR-01 message processing off the UI thread | 2 / 3, 4; 4 / 1 |
| NFR-02 display update ≤ 1 s | 2 / 4; 4 / 1, 2 |
| NFR-03 500/2,000 msg/s, zero ingress drops in envelope | 4 / 2, 3 |
| NFR-04 process memory ≤ 4 GB | 4 / 5 |
| NFR-05 Linux/Windows parity | 4 / 7, 8 |

## 8. Backlog

- **Compact layout for small screens (D44), requested by the user 2026-12-15.** Works from a 1366×768 laptop down to a 960×600 dp minimum window: compact top bar below 1440 dp, tree columns dropping by pane width with "Hidden: …" and row tooltips, the tree and history folding to rails, More ▾ and two-line history in a narrow Inspect, one-line metadata on short windows, a gutter that fits its digits, status counters behind +N more by rank with the update hint kept whole (Evicted turns amber when non-zero, as in the mockup), dialogs clamped to the screen. Plan [2026-12-15-compact-layout](2026-12-15-compact-layout.md). Implemented 2026-12-15 on `docs/compact-layout`: `./gradlew check` green (unit/UI 843, 1 skipped) after a fresh-context review and its fixes. Open: whether the update hint or a warning gives way when four warnings and the hint don't fit at 960 dp (asked), the user's GUI check at 1366×768 on Linux and Windows, and the merge.

- **First start and feature tour (D45), requested by the user 2026-12-15.** Welcome card while no profile is saved (Create a profile, Take the tour, Import profiles…) and a seven-stop spotlight tour on Reveal 5.2.3, on sample data from an in-process broker when started from the welcome card and on the current workspace from About. Plan [2026-12-15-first-start-and-tour](2026-12-15-first-start-and-tour.md). Implemented 2026-12-15 on `docs/onboarding-tour`: `./gradlew check` green (unit/UI 796, 1 skipped), `integrationTest` 45/45. Open: the user's GUI check on Linux and Windows (keyboard focus in the real window, the tour from About), and the merge.

- **2026-11-07 code review remediation — implemented 2026-11-08 (gates A–D: D24–D27), on `main`.** All nine findings fixed with regressions; unit 433/433, integration 33/33, cardinality and burst load runs pass ([evidence](../../evidence/review-remediation.md)). PFX `AppGraphIT` passes from a Linux-filesystem checkout and is intermittent from `/mnt/c`; that gate stays open. Nine grounded findings and one repeatable PFX integration failure are preserved in [review evidence](../../evidence/code-review-2026-11-07.md). Proposed retention/topology/UI decisions are in [remediation design](../specs/2026-11-07-review-remediation-design.md); task order, regressions and release gates are in [remediation plan](2026-11-07-review-remediation.md). Existing O1/O2/O3 and D14 remain open.

- **Tree multi-select actions (D28), requested by the user 2026-11-12.** Bulk clear retained and copy latest from a tree context menu. Plan [2026-11-12-tree-multi-select-actions](2026-11-12-tree-multi-select-actions.md), Implemented 2026-11-12 (`./gradlew check` green, unit/UI 485/485), on `main`. `integrationTest` 34/34 including `RetainedClearIT` on 2026-11-24. Open: the user's GUI check, the Windows run.

Work found during execution that belongs to no current task goes here with the slice it should land in.

- **Tree columns: choose columns and drag the Topic width (D47), requested by the user 2026-12-16.** A Columns ▾ menu (also on right-click on the column header and on the "Hidden: …" line) switches Topics, Messages, Last and the payload preview on or off; a grip on the header sets the Topic width (double-click for automatic), and the preview gets the rest. "Keep this layout after restart" in the same menu, off by default, saves columns and width with the profile. Mockup approved 2026-12-16; [design](../specs/2026-12-16-tree-columns-design.md), [plan](2026-12-16-tree-columns.md). Implemented 2026-12-16 on `docs/tree-columns`.
- **App settings page, raised by the user 2026-12-16; open.** The app has no place for app-wide settings yet (window size and splitter are saved without one). Not designed: the user wants one later, when there are settings to put on it. D47 keeps its only preference in the Columns ▾ menu so it doesn't need this page.
- **Profile transport and security modes (D22), requested by the user 2026-11-05.** Plain MQTT and WebSocket (`ws`/`wss`) next to mTLS, plus TLS without a client certificate. Plan [2026-11-05-profile-transport-security](2026-11-05-profile-transport-security.md). Merged to `main` 2026-11-05 (unit and integration suites green). The user checked plain TCP and WebSocket against the local EMQX in the GUI on 2026-11-06, together with the clearer handshake error (D23). Open: the Windows run.
- **Packaging exploration (Linux and Windows), after slice 4; requested by the user 2026-11-04.** Linux part done 2026-11-04 (D16, `docs/evidence/packaging.md`); open: Windows run on the user's machine, an app icon, `openwiki/operations/packaging.md` (regenerated by the OpenWiki workflow, not hand-edited). Compare three routes and pick one per platform, with evidence:
  1. **Compose Multiplatform native distribution** (current: `nativeDistributions`, `createDistributable`; see https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html). Check: installer formats (MSI/EXE, DEB/RPM), signing, `modules(...)` vs. `suggestRuntimeModules`, ProGuard release build, per-user vs. system install on Windows, upgrade UUID, file-system paths of the bundled runtime.
  2. **Plain `jpackage`** (https://dev.java/learn/jvm/other-tools/jpackage/) with a `jlink` runtime built by us. Check: what we gain over the Compose wrapper (launcher options, `--java-options` for ZGC, app-image vs. installer, WiX on Windows), and whether keeping our own Gradle task is worth it.
  3. **Arch Linux package** following https://manual.archlinux.page/package-guidelines/java/ — a PKGBUILD that depends on a system `java-runtime` instead of bundling one, jars under `/usr/share/java/<pkg>/`, a launcher script in `/usr/bin` that sets our JVM options (D15), desktop entry and icon. Check: JDK 25 availability as `java-runtime`, Skiko native libraries per architecture, and how the launcher picks the JVM (`archlinux-java`).
  Deliverables: a decision record in this log with the chosen route per platform, a working build for each, size and start-up time of each candidate, and updated `docs/release/platform-smoke.md` and `openwiki/operations/packaging.md`. Windows runs need the user's machine.
- **Fewer native objects per payload row, after slice 4; found 2026-11-04.** Done 2026-11-04 (memory.md iteration 4): rows and gutter are painted as Skia paragraphs closed right after drawing; off-screen scroll probe peak 7.38 GB → 1.25 GB, flat; parity with Compose text is tested. Open: the user's hand-scroll re-check. Fast scrolling through a 25 MB JSON payload builds a Skia paragraph with one style span per JSON token for every row that scrolls past; the native objects behind them are freed only when the GC collects their wrappers, so RSS peaked at 2.6 GB (+1.35 GB native) even with D15's settings. Options: draw the row colouring directly (one text run + background draws) instead of a styled paragraph per row, cache laid-out rows, or merge adjacent spans. Gate: the scroll peak in docs/evidence/memory.md drops substantially; measure the same way (NMT + RSS, user scrolls the minified JSON).
- **Slice 4 cleanup: deferred minors from the final review (2026-11-04).** Done 2026-11-04 on branch `backlog-slice4-cleanup`: 1, 3, 4 in the load runner (verified by `loadBurst -PappDir`, run `retainedBurst-20261104-131412`); 2 and 8 in the evidence docs; 5 and 6 test-first. 7 did not reproduce (with slf4j-api and no provider, jboss-logging 3.6.3 picks JUL, where the handler was), but logging no longer depends on that probe: see D10. Fix each test-first where it is code:
  1. `ScenarioRunner` leaves the retained `load/probe` and, for `loadBurst`, 20,000 retained `load/burst/...` messages on the broker; on a shared broker (`-Pbroker`) later runs get a 20k burst on subscribe and the probe "ready" check passes immediately. Clear them at the end of a run (or document it).
  2. `docs/release/platform-smoke.md:8` quotes stale JVM options; the shipped options are D15's (`-XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000` …).
  3. Load runs use the classpath JVM, not the packaged app directory, so the jlink module set never ran under load. Run one `loadBurst` against the app directory (Task 9 step 2 asks for the packaged distributable).
  4. `ScenarioRunner.launchApp` overrides `XDG_CONFIG_HOME`/`APPDATA` but not `XDG_STATE_HOME`/`LOCALAPPDATA`, so load runs log into the user's real `~/.local/state/mqtt-discover/mqtt-discover.log`.
  5. If the ingress queue is full during an environment switch, old-generation records dropped after `resetFor` are counted as loss and set "Counts incomplete since …" for the new environment, which lost nothing.
  6. `ConnectionManager` logs connect failures with the data-class `toString` (`Refused(reason=…, credentialsRejected=true)`); use `error.message` like the other log calls.
  7. Launched without `-Djava.util.logging.manager` (for example from the IDE), jboss-logging binds to oshi's binding-less slf4j and the log file stays empty; set the provider or manager property at the top of `main`.
  8. The `withFrameNanos` frame-recording loop keeps Compose rendering during every load run; say so next to the frame and RSS numbers in `docs/evidence/memory.md` and `release-gates.md`.
