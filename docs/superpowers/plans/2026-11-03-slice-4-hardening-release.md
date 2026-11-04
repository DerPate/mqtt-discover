# Slice 4 — Performance Verification, Overload, Isolation, Release — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-explorer-master.md`.

**Goal:** Produce the evidence that the first usable release meets the spec's performance, memory and isolation gates on Linux and Windows. Make overload visible, add diagnostics and logging, and ship distributables with a bundled runtime and a generated repository wiki (OpenWiki).

**Architecture:** No new runtime components. This slice adds instrumentation (latency stages, frame stalls, resident memory, all written to a JSON diagnostics report), a separate `loadtest` source set holding a load generator and scenario runner, overload and isolation tests, JBoss Logging with a rotating file, and Compose `createDistributable` packaging.

**Tech Stack:** HiveMQ MQTT client (load generator), Testcontainers HiveMQ, JBoss Logging + JBoss LogManager, Compose Desktop native distributions.

**Spec:** §6 (One-second update requirement, Capacity and overload, Four-gigabyte memory envelope), §9 (acceptance checks), §13 (NFR-01…05), §16 (Diagnostics, packaging), §17 (Verification protocol and release gates).

## Global Constraints

- Measure at the MQTT callback, not at the generator's send rate. A retained burst below 2,000 callback deliveries/s fails the burst gate (§17).
- The burst gate allows zero ingress drops within the agreed envelope. History eviction is still allowed (§9).
- The ≤ 1 s staleness check covers callback → processed → handoff → display, measured separately per stage (§6).
- The process memory ceiling is 4,000,000,000 resident bytes throughout every run. A plateau after warm-up is required (§6, §17).
- Logs never contain payloads, private keys, passwords or full property contents (§16).
- Release artifacts are built and tested on their target OS with a bundled runtime. Installer formats stay open (D12).
- Record broker/client versions, OS, CPU/RAM, heap/native settings, payload sizes, QoS, topic distribution and peak memory for every run (§17).

## Review Focus

1. **Network drop and resume** (laptop sleep, Wi-Fi switch): the app goes from Reconnecting through a bounded backoff back to Connected, and subscriptions are re-applied. There is no reconnect storm and no duplicate tree. Test is in task 4.
2. **Broker restart during a retained burst**: ingress keeps working, counters stay consistent, and the subscriptions come back. Test is in task 4.
3. **Log directory not writable** (locked-down Windows profile): the app starts and runs, the status area shows a warning, and nothing crashes. Test is in task 6.
4. **Windows display scaling at 150 % and 200 %**: the tree columns, history column and publish bar stay usable and readable. This is a manual check in task 9.
5. **An 8-hour session that crosses a daylight-saving change**: ages and history timestamps stay correct (monotonic ages, local wall-clock display). Check this in the soak run in task 5.

---

### Task 1: End-to-end instrumentation and diagnostics report

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/diag/{FrameStallRecorder,DiagnosticsReport}.kt`
- Modify: `UiBridge.kt`, `ui/AppWindow.kt` (frame loop), `Main.kt` (report system property)
- Test: `src/test/kotlin/app/mqttexplorer/diag/{DiagnosticsReportTest,FrameStallRecorderTest}.kt`

**Interfaces:**
- Consumes: `LatencyRecorder`, `ProcessMemory`, `IngressQueue.counters`, `HistoryStore`, `MemoryGovernor`.
- Produces:
  - `class FrameStallRecorder { fun onFrame(nanos: Long); fun snapshot(): FrameStats }`, `data class FrameStats(val frames: Long, val p95FrameGapMs: Double, val stallsOver250Ms: Long, val maxGapMs: Double)`
  - `class DiagnosticsReport(...) { fun write(path: Path) }`. It is written every 10 s and on exit when `-Dmqttexplorer.report=<path>` is set. The JSON contains: environment (OS, CPUs, RAM, JVM args, versions), latency summaries per stage, frame stats, counters (received, processed, ingress loss, payloads rejected, latest dropped, history evicted, untracked), and peak and current resident bytes.

- [ ] **Step 1: Write the failing tests:** the report round-trips through Jackson with every field present; a frame-gap sequence with one 300 ms gap gives `stallsOver250Ms == 1`; the report contains no payload text (feed records with the payload "SECRET-PAYLOAD" and assert its absence).
- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.diag.*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. The frame loop is a `LaunchedEffect(Unit) { while (true) withFrameNanos(recorder::onFrame) }`, active only while the report property is set.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(diag): latency, frame stall and memory diagnostics report"`

---

### Task 2: Load generator and scenario runner

**Files:**
- Modify: `build.gradle.kts` (source set `loadtest` depending on `main` and `test` outputs; tasks `loadNormal`, `loadBurst`, `loadLarge`, `loadCardinality` of type `JavaExec`)
- Create: `src/loadtest/kotlin/app/mqttexplorer/load/{LoadGenerator,Scenarios,ScenarioRunner,RunRecord}.kt`
- Create: `docs/evidence/README.md` (how to run each scenario, including on Windows)

**Interfaces:**
- Produces: `object Scenarios { val normal; val retainedBurst; val largeMessage; val cardinalityGrowth }`, with the fixtures copied from spec §17:
  - **normal:** 250 exact topics, 500 msg/s, 30 min, 1 KiB UTF-8 payloads.
  - **retainedBurst:** preload 20,000 exact retained topics, then the app subscribes, and the callback rate is measured. Broker-side pacing is allowed; there is no client-side throttle.
  - **largeMessage:** separate 25 MB text and JSON records, including single-line minified JSON, published while the normal traffic runs.
  - **cardinalityGrowth:** add 1,000 new topics/s until the topology limit triggers.

  The runner takes `--broker <host:port> --tls <profile.json path>`, or uses `HiveMqTlsBroker` when no broker is given. It launches the app (`./gradlew run` with `-Dmqttexplorer.report`), runs the generator, and writes `RunRecord` JSON plus the app's report to `build/loadtest/<scenario>-<timestamp>/`.

- [ ] **Step 1:** Implement the generator with HiveMQ async clients (4 connections, per-topic round robin, `Semaphore` pacing).
- [ ] **Step 2:** Run `./gradlew loadNormal -Pduration=PT2M` (short smoke). Expected: a run directory with `run.json` and `report.json`, ingress loss 0, callback p95 present.
- [ ] **Step 3:** Run `./gradlew loadBurst`. Expected: `report.json` shows ≥ 2,000 callback deliveries/s during the burst window. If HiveMQ CE's default pacing delivers fewer, raise the broker-side throughput (in-flight window / client receive maximum) in the fixture and record the change. Do not throttle the client.
- [ ] **Step 4:** Commit: `git commit -m "test(load): scenario runner for normal, burst, large and cardinality workloads"`

---

### Task 3: Overload visibility and topology policy

**Files:**
- Modify: `IngressQueue.kt` (`lossSince: Instant?`), `UiRevision`/`StatusCounters` (`countsIncompleteSince: Instant?`), `ui/tree/TreePane.kt`, `ui/status/StatusStrip.kt`, `TopicIndex.kt` (final policy per O3)
- Test: `src/test/kotlin/app/mqttexplorer/runtime/OverloadOutcomesTest.kt`, `src/test/kotlin/app/mqttexplorer/ui/status/OverloadUiTest.kt`

- [ ] **Step 1:** Using the cardinality-growth run results, decide O3 with the user: keep the slice 2 policy ("stop adding new topics, mark the inventory incomplete") or prune the least-active branches. Also agree the copy for the "counts incomplete after ingress loss" marker. Proposed: tree header "Counts incomplete since HH:MM:SS: N messages were dropped before processing." Record both in the master decision log and the spec §14 agreed layout.
- [ ] **Step 2: Write the failing tests:** four forced conditions, using tiny `RuntimeLimits`: ingress loss, payload rejection, history eviction, topology limit. Each produces exactly its own counter and its own visible text, and no other. An ingress loss sets `countsIncompleteSince`, and Clear workspace resets it.
- [ ] **Step 3:** Run `./gradlew test --tests '*Overload*'`. Expected: FAIL.
- [ ] **Step 4:** Implement the agreed policy and copy.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `git commit -m "feat: distinct overload outcomes and incomplete-count marker"`

---

### Task 4: Reconnect and environment isolation tests

**Files:**
- Test: `src/test/kotlin/app/mqttexplorer/IsolationIT.kt` (`@Tag("integration")`)

- [ ] **Step 1: Write the tests**

```kotlin
@Test fun `rapid profile switching never mixes trees, history or callbacks`()   // brokers A and B with distinct topic prefixes a/# and b/#, traffic on both; switch 20× in 10 s; after each switch the workspace contains only the active prefix
@Test fun `draft from A is never published to B`()   // copy from A, switch to B, Send blocked or Unknown; B's subscriber receives nothing
@Test fun `network drop and resume reconnects with backoff and re-subscribes`()   // docker pause broker 15 s, unpause → Reconnecting attempts ≥ 2 then Connected, subscriptions Active (Review Focus 1)
@Test fun `broker restart during retained burst recovers`()   // restart container mid-burst (Review Focus 2)
@Test fun `user disconnect during reconnect stops retries`()
```

- [ ] **Step 2:** Run `./gradlew integrationTest --tests '*IsolationIT*'`. Expected: PASS. Fix any failures in the owning component (`ConnectionManager`, `StateOwner`, `PublishService`) with a unit test that reproduces each one first.
- [ ] **Step 3:** Commit: `git commit -m "test: environment isolation and reconnect resilience"`

---

### Task 5: Memory budget verification and JVM settings

**Files:**
- Modify: `build.gradle.kts` (`run` and distribution `jvmArgs`)
- Create: `docs/evidence/memory.md`

- [ ] **Step 1:** Set the JVM args `-Xmx2g -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError`, keep G1 as the default collector, and record the settings in the master decision log.
- [ ] **Step 2:** On Linux, run `loadNormal` for the full 30 min with `loadLarge` overlapping in the second half, then `loadCardinality`. Expected: `report.json` peak resident bytes ≤ 4,000,000,000 and no sustained growth after warm-up and budget saturation (the last 10 min slope < 1 MB/min).
- [ ] **Step 3:** Repeat on Windows (memory from `ProcessMemory` working set, cross-checked once with Task Manager or `Get-Process`).
- [ ] **Step 4:** If either run exceeds the budget, tune `RuntimeLimits` (payload budget, history count) and the JVM args, re-run, and record each iteration in `memory.md`. Resolve O3's memory split in the master log.
- [ ] **Step 5:** Commit: `git commit -m "perf: verified memory envelope and JVM settings"`

---

### Task 6: Logging

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/diag/Logging.kt`, `src/main/resources/logging.properties`
- Modify: `build.gradle.kts` (`org.jboss.logging:jboss-logging`, `org.jboss.logmanager:jboss-logmanager`; JVM arg `-Djava.util.logging.manager=org.jboss.logmanager.LogManager`), `ConnectionManager`, `SubscriptionManager`, `PublishService`, `ProfileStore` (log events)
- Test: `src/test/kotlin/app/mqttexplorer/diag/LoggingTest.kt`

**Interfaces:**
- Produces: `object Logging { fun init(dir: Path = ConfigLocation.logDirectory()): Path? }`. It returns `null` and the UI shows the warning "Logging is off: <dir> isn’t writable." when the directory is not writable. It uses a size-rotating file `mqtt-explorer.log`, 10 MB × 5. Add `ConfigLocation.logDirectory()`: Linux `$XDG_STATE_HOME/mqtt-explorer` or `~/.local/state/mqtt-explorer`; Windows `%LOCALAPPDATA%\mqtt-explorer\logs`.

- [ ] **Step 1: Write the failing tests:** connect, subscribe and publish events are logged with topic and byte count, but with no payload, password, or property values ("SECRET" is used in the payload, the correlation data and the password, and is never found in the log file); an unwritable directory returns `null` (Review Focus 3).
- [ ] **Step 2:** Run `./gradlew test --tests '*LoggingTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with `org.jboss.logging.Logger`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(diag): rotating log without payloads or secrets"`

---

### Task 7: Distributables for Linux and Windows

**Files:**
- Modify: `build.gradle.kts` (`compose.desktop.application.nativeDistributions`: `packageName = "mqtt-explorer"`, `packageVersion`, `modules(...)` from `./gradlew suggestRuntimeModules`, `jvmArgs` from task 5 and 6)
- Create: `docs/release/platform-smoke.md`

- [ ] **Step 1:** Run `./gradlew suggestRuntimeModules` and add the result, making sure `jdk.crypto.ec`, `java.naming` and `jdk.unsupported` are present if suggested.
- [ ] **Step 2:** On Linux, run `./gradlew createDistributable`. Expected: `build/compose/binaries/main/app/mqtt-explorer/bin/mqtt-explorer` starts with the bundled runtime on a machine without Java.
- [ ] **Step 3:** On Windows, run `gradlew.bat createDistributable`. Expected: `mqtt-explorer.exe` starts with the bundled runtime.
- [ ] **Step 4:** Write `platform-smoke.md` with the checklist from spec §17, done on both OSes: certificate selection through native dialogs, PFX password, clipboard copy, publish, configuration and log paths, packaged launch, HiDPI at 150 % and 200 % (Review Focus 4), and a restart that restores profiles but no history.
- [ ] **Step 5:** Commit: `git commit -m "build: Linux and Windows distributables with bundled runtime"`

---

### Task 8: Repository wiki (OpenWiki)

The release candidate ships with its documentation. The wiki is generated from the finished source in this slice, not written afterwards.

**Files:**
- Create: `.openwikiignore` (`build/`, `.gradle/`, `.superpowers/`, `.kotlin/`), and `openwiki/**`, which the OpenWiki lifecycle generates
- No source changes: wiki generation never modifies source code (openwiki skill boundary)

- [ ] **Step 1:** Make sure tasks 1–7 are committed and the tree is clean, so the wiki describes what ships. Resolve the root with `git rev-parse --show-toplevel`.
- [ ] **Step 2:** Follow the `openwiki` skill exactly. Call `openwiki_begin` with mode `init` (or `update` if `openwiki/` already exists). In the planning phase:
  - **Taxonomy:** around systems and workflows, not directories. At least:
    - connection lifecycle and mTLS
    - profiles and configuration
    - ingress → state owner → UI bridge
    - topic index and tree
    - history, payload ledger and memory governor
    - payload viewer, formatting and search
    - publisher and outcomes
    - diagnostics and logging
    - load harness and release gates
    - packaging
    - testing (unit, Compose UI, Testcontainers ITs)
  - Include `/openwiki/quickstart.md`.
  - Use the spec (`mqtt-explorer-design-spec.md`), the master decision log and `docs/evidence/` as seed context. The code is the authority: where the spec and the code disagree, the page describes the code and names the gap.
  - Submit the plan with `openwiki_submit_plan`, with meaningful `relatedPages`.
- [ ] **Step 3:** Run the page loop: `openwiki_next_page` → research → write exactly that page with OKF frontmatter → `openwiki_submit_page`, with at least one Claim citing `repo://` spans. Work sequentially. Spawn no subagents, and never edit `openwiki/.claims`, `.run.json`, indexes or provenance.
- [ ] **Step 4:** When `openwiki_next_page` returns `complete`, call `openwiki_finish`. Expected: `complete`. Do not report the wiki as done before that.
- [ ] **Step 5:** Spot-check with `openwiki_search` for three questions a new maintainer would ask: "how is a QoS 2 publish outcome reported", "what happens to the draft on environment switch", and "where is resident memory measured". Each must return a relevant section.
- [ ] **Step 6:** Commit: `git commit -m "docs: repository wiki (OpenWiki) for the release candidate"`

---

### Task 9: Release gates

**Files:**
- Create: `docs/evidence/release-gates.md`

- [ ] **Step 1:** Ask the user for O1 (payload distribution, burst duration and cardinality) and O2 (benchmark machines, supported OS versions). Replace the §17 fixture values in `Scenarios` if they provide real distributions.
- [ ] **Step 2:** On the benchmark machine for each OS, run the §17 table (normal soak, retained burst, large message, cardinality growth, failure matrix) with the packaged distributable. Record every value §17 requires.
- [ ] **Step 3:** During each load run, drive the interactions §17 lists by hand or by script (tree expansion, scrolling, history selection, publisher editing) and record `FrameStats` (target p95 < 100 ms, no stalls > 250 ms).
- [ ] **Step 4:** Walk through the full §9 acceptance list and mark each item pass/fail with a link to its evidence.
- [ ] **Step 5:** Run the platform smoke checklist (task 7) on the release build for both OSes.
- [ ] **Step 6:** Release gate: `openwiki/` exists, its last run finished `complete`, and it was generated after the last source commit of the release. If the source changed after task 8, run `openwiki_begin` in `update` mode and finish it. Link `openwiki/quickstart.md` from `docs/evidence/release-gates.md`.
- [ ] **Step 7:** Update the master status board (slice 4 → Done, "release candidate") and commit: `git commit -m "docs: release gate evidence"`
