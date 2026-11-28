# Slice 5 — Message Diff and JSON Lines Export — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`.

**Goal:** A **Changes** view in Inspect that shows what changed from one message to the next (or against a held base), and JSON Lines export of a topic or subtree, with an optional Jira header.

**Architecture:** A pure, budgeted line diff (`compare.TextDiff`, java-diff-utils) runs inside `CompareJobs`, a cancellable worker shaped like `PayloadJobs`. The base and the predecessor are chosen on the state-owner thread (`Selection`) and travel in `SelectionSnapshot`. Records in use are held in `PayloadLedger` under the new holders `COMPARE` and `EXPORT`. Export snapshots record references in one `withState` call, then streams JSON Lines with Jackson on `Dispatchers.IO` to `<dest>.part` and moves it atomically into place.

**Tech Stack:** Kotlin, Compose Desktop, `io.github.java-diff-utils:java-diff-utils:4.18` (new), Jackson core streaming (already in the build).

**Spec:** `docs/superpowers/specs/2026-11-28-slice-5-diff-export-design.md` (read it first; decision D33). Also spec §5, §13 (FR-11, FR-12), §14, §15.

## Global Constraints

- Diff and export are explicit user actions, never automatic; reception never pauses.
- Diff is a text diff; JSON payloads are formatted with `JsonStreamFormatter` first, other text is compared raw. No semantic JSON diff.
- Unified layout only: `−` removed rows (`Tokens.err` tint), `+` added rows (`Tokens.ok` tint), 3 context lines, collapsed runs "… N unchanged lines …".
- `DiffLimits` defaults: `maxLinesPerSide = 50_000`, `maxBytesPerSide = 16_000_000`, `maxLineLength = 10_000`, `maxOutputRows = 20_000`, `maxOutputBytes = 8_388_608`.
- Declined copy: "Comparison isn’t available: {reason}." Reasons: "each side is limited to 50,000 lines", "each side is limited to 16.0 MB", "a single line is longer than 10,000 characters", "the payload is not UTF-8 text", "the payload was not kept (over the size or memory limit)".
- Other diff copy: "No earlier message in history to compare with.", "This is the base.", "The two messages are identical.", "Showing the first N changes." (truncated).
- Export never writes passwords, certificate/key paths, the username or the **client ID**. `ExportSource` has no field for them.
- Export modes: "For scripts" (default, no header) and "For sharing (Jira)" (one `kind:"header"` line first). Every message line has `kind:"message"`.
- Export copy: "Exported N records to {file}." plus, if any, " N payloads were no longer available and are marked payloadRetained=false."; "Export failed: {reason}. Nothing was written to {file}."; "Export cancelled. Nothing was written to {file}."; "Nothing to export: {path} has no messages in history."
- Rows are painted with `PaintedRowText`, never Compose `Text` per row (AGENTS.md, memory.md iteration 4).
- Never log payloads or property values; topics, sizes and outcomes only (`LoggingTest`).
- Visible UI follows `mockup/layout-mockup.html` and spec §14; the export dialog needs user agreement on its mockup before it is implemented (Task 6 step 1 is a stop point).
- `./gradlew check` passes before every commit; no detekt baseline growth.

## Review Focus

1. **Base or predecessor evicted while the diff runs**: both records are held as `COMPARE` from job start until the result is replaced, so the diff completes and the ledger is balanced afterwards. Test in Task 3.
2. **Stepping quickly through history** (many clicks within one diff's runtime): only the last selection's result is shown, and no `COMPARE` holds leak. Test in Task 3.
3. **Two near-identical 25 MB single-line JSON payloads**: formatting may exceed the 16 MB format budget; then the raw comparison is declined for line length, with a reason, and nothing hangs. Test in Task 1.
4. **Environment switch or Clear workspace with a base set**: the base is released and the slot disappears; no `COMPARE` hold remains. Test in Task 2.
5. **Export of a subtree whose path is a prefix of a sibling** (`a/b` vs `a/bc`): only `a/b` and `a/b/…` are exported. Test in Task 4.

---

### Task 1: Budgeted text diff engine

**Files:**
- Modify: `gradle/libs.versions.toml` (add `java-diff-utils = "4.18"` and the library alias), `build.gradle.kts` (implementation dependency)
- Create: `src/main/kotlin/app/mqttdiscover/compare/TextDiff.kt`, `src/main/kotlin/app/mqttdiscover/compare/DiffResult.kt`
- Test: `src/test/kotlin/app/mqttdiscover/compare/TextDiffTest.kt`

**Interfaces:**
- Consumes: `ByteSource` (`core`).
- Produces:
  - `data class DiffLimits(val maxLinesPerSide: Int = 50_000, val maxBytesPerSide: Int = 16_000_000, val maxLineLength: Int = 10_000, val maxOutputRows: Int = 20_000, val maxOutputBytes: Int = 8_388_608, val context: Int = 3)`
  - `enum class DiffKind { SAME, ADDED, REMOVED, GAP }`
  - `data class DiffRow(val kind: DiffKind, val leftLine: Int?, val rightLine: Int?, val text: String, val gapLines: Int = 0)`: line numbers are 1-based; a `GAP` row has empty text and the number of collapsed lines in `gapLines`.
  - `sealed interface DiffResult { data class Rows(val rows: List<DiffRow>, val changedLines: Int, val identical: Boolean, val truncated: Boolean, val estimatedBytes: Long) : DiffResult; data class Declined(val reason: String) : DiffResult; data object Cancelled : DiffResult }`
  - `object TextDiff { fun compare(left: ByteSource, right: ByteSource, limits: DiffLimits = DiffLimits(), isActive: () -> Boolean): DiffResult }`
  - `changedLines` = for each delta, `max(removed, added)` summed. `estimatedBytes` = sum of `2 * text.length + 48` per row (for the ledger).

- [ ] **Step 1: Write the failing tests** in `TextDiffTest`:
  - `identical inputs are identical with no changed lines`: `identical == true`, `changedLines == 0`, rows all `SAME` or a single `GAP`.
  - `one changed value gives one REMOVED then one ADDED row`: two 22-line formatted JSON texts that differ in line 4 give rows `…SAME(3), REMOVED(left 4), ADDED(right 4), SAME(5..7), GAP(gapLines = 15)` and `changedLines == 1`.
  - `context is three lines and gaps collapse the rest`: changes at lines 4 and 21 of 22 give exactly one `GAP` between the hunks, whose `gapLines` equals the hidden count.
  - `lines over budget are declined`: 50,001 lines → `Declined("each side is limited to 50,000 lines")`.
  - `bytes over budget are declined`: 16,000,001 bytes → `Declined("each side is limited to 16.0 MB")`.
  - `a long single line is declined` (Review Focus 3): two 25 MB single-line inputs → `Declined("a single line is longer than 10,000 characters")`, returning within 2 s.
  - `invalid UTF-8 is declined`: bytes `0xC3 0x28` → `Declined("the payload is not UTF-8 text")`.
  - `output over maxOutputRows or maxOutputBytes is truncated`: with `DiffLimits(maxOutputRows = 10)` 50 changed lines → `truncated == true`, `rows.size <= 10`; same with `maxOutputBytes = 200`.
  - `cancellation before diffing returns Cancelled`: `isActive = { false }` → `Cancelled`.
  - `nested JSON with repeated closing lines keeps hunks readable`: a formatted object with three sibling sub-objects where the middle one gains a key gives exactly one `ADDED` row (the new key) and no `REMOVED` row. If java-diff-utils fails this, stop and report (design §4 risk); don't work around it.
- [ ] **Step 2:** Run `./gradlew test --tests '*TextDiffTest*'`. Expected: FAIL (unresolved `TextDiff`).
- [ ] **Step 3: Implement** `TextDiff.compare` in `compare/TextDiff.kt`: check the byte budget, decode with a strict UTF-8 `CharsetDecoder` (`CodingErrorAction.REPORT`), split on `\n` (strip a trailing `\r`), check the line count and line length, call `isActive`, run `DiffUtils.diff(leftLines, rightLines)`, call `isActive` again, then walk the deltas to build rows with `context` lines and `GAP` rows, stopping at either output cap (`truncated = true`). The library isn't interruptible; the input budgets bound its runtime.
- [ ] **Step 4:** Run `./gradlew test --tests '*TextDiffTest*'`. Expected: PASS. Then run `./gradlew suggestRuntimeModules` and confirm that no new JDK module is needed (update `nativeDistributions.modules(...)` if one is).
- [ ] **Step 5: Commit:** `git commit -m "feat(compare): budgeted text diff on java-diff-utils"`

---

### Task 2: Base and predecessor on the state owner

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/runtime/PayloadLedger.kt` (`Holder` gains `COMPARE`, `EXPORT`), `src/main/kotlin/app/mqttdiscover/runtime/Selection.kt`, `src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt`
- Test: `src/test/kotlin/app/mqttdiscover/runtime/SelectionBaseTest.kt`

**Interfaces:**
- Produces:
  - `enum class Holder { HISTORY, LATEST, PINNED, DRAFT, FORMATTED, COMPARE, EXPORT }`
  - `data class BaseEntry(val receiveId: Long, val receivedAt: Instant, val size: Int, val stillInHistory: Boolean)`
  - `SelectionSnapshot` gains: `val base: BaseEntry?`, `val compareWith: MessageRecord?` (the base if set, else the history entry just older than `shown`, else `null`), `val compareRevision: Long` (increments whenever `shown` or `compareWith` changes), `val previousReceiveId: Long?` (id of the predecessor entry for the history marker; `null` while a base is set).
  - `StateOwner.setBase(receiveId: Long)`, `StateOwner.clearBase()`.
- Rules: the base is held as `Holder.COMPARE` and `history.pin`-ned exactly like a pin; it is released on `select` of another path, `clear()` (so Clear workspace and `resetFor` release it) and `clearBase()`. Setting a base on the shown entry is allowed (the view then says "This is the base.").

- [ ] **Step 1: Write the failing tests** in `SelectionBaseTest` (using the `rec` helper from `runtime` tests):
  - `predecessor is the next older history entry`: three records on `a`; with nothing pinned, `compareWith` is the second newest; pinning the second gives the oldest; pinning the oldest gives `null`.
  - `base replaces the predecessor and survives eviction`: set the base on the oldest record, push records until it leaves history; `base.stillInHistory == false`, `compareWith` is still that record, and `ledger` reports it held by `COMPARE`.
  - `compareRevision changes when base or shown changes and not otherwise`.
  - `select of another path, clear and resetFor release the base` (Review Focus 4): after each, `base == null` and `ledger.count(Holder.COMPARE) == 0` (add an internal count accessor if none exists).
- [ ] **Step 2:** Run `./gradlew test --tests '*SelectionBaseTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** in `Selection` (owner thread only) and expose `setBase`/`clearBase` through `StateOwner.post`, as `pin` does.
- [ ] **Step 4:** Run `./gradlew test --tests '*SelectionBaseTest*' --tests '*runtime*'`. Expected: PASS.
- [ ] **Step 5: Commit:** `git commit -m "feat(runtime): comparison base and predecessor in the selection"`

---

### Task 3: Compare jobs

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/compare/CompareJobs.kt`, `src/main/kotlin/app/mqttdiscover/compare/CompareView.kt`, `src/main/kotlin/app/mqttdiscover/compare/DiffText.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/AppGraph.kt` (`val compareJobs = CompareJobs(stateOwner, limits)`)
- Test: `src/test/kotlin/app/mqttdiscover/compare/CompareJobsTest.kt`, `src/test/kotlin/app/mqttdiscover/compare/DiffTextTest.kt`

**Interfaces:**
- Consumes: `TextDiff`, `DiffLimits`, `DiffResult` (Task 1); `SelectionSnapshot.compareWith`, `base`, `compareRevision`, `Holder.COMPARE` (Task 2); `JsonStreamFormatter.format`, `RuntimeLimits.formatBudgetBytes`.
- Produces:
  - `enum class CompareAgainst { PREVIOUS, BASE }`
  - `sealed interface CompareView { val compareRevision: Long; data class None(override val compareRevision: Long); data class Loading(override val compareRevision: Long); data class NoPredecessor(override val compareRevision: Long); data class SameAsBase(override val compareRevision: Long); data class Declined(override val compareRevision: Long, val reason: String); data class Ready(override val compareRevision: Long, val against: CompareAgainst, val from: Instant, val to: Instant, val formattedJson: Boolean, val result: DiffResult.Rows) }`
  - `class CompareJobs(owner: StateOwner, limits: RuntimeLimits, diffLimits: DiffLimits = DiffLimits(), dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)) { val view: StateFlow<CompareView>; fun show(shown: MessageRecord?, other: MessageRecord?, against: CompareAgainst, compareRevision: Long); fun stop() }`. `stop()` cancels and releases every `COMPARE` hold the jobs own (called when leaving the Changes view).
  - `object DiffText { fun render(v: CompareView.Ready, zone: ZoneId): String }`: first line `Changes {HH:MM:SS} → {HH:MM:SS}` (then ` (vs base)` when `against == BASE`), then rows prefixed `- `, `+ `, `  `, and `… N unchanged lines …` for gaps.
- Rules: `other == null` → `NoPredecessor`; `shown === other` → `SameAsBase`; a side whose `payload == null` with `payloadSize > 0` → `Declined("the payload was not kept (over the size or memory limit)")`. If both sides format as JSON (`FormatResult.Formatted`), diff the formatted copies (`formattedJson = true`), else diff the raw payloads. The job holds both records' payloads, formatted copies and `estimatedBytes` of the result as `COMPARE` (`retainMetadata` with the result as identity), and releases the previous job's holds in `NonCancellable` before it publishes. It publishes only while its token is current (same pattern as `PayloadJobs.show`).

- [ ] **Step 1: Write the failing tests** in `CompareJobsTest`:
  - `diff against previous formats JSON first`: two JSON records → `Ready(formattedJson = true)` with one `REMOVED` and one `ADDED` row.
  - `missing predecessor and same-as-base states`.
  - `evicted base still compares` (Review Focus 1): hold a record as base, evict it from history before `show`, result is `Ready`; after `stop()` the ledger holds nothing as `COMPARE`.
  - `rapid shows publish only the last result and leave no holds` (Review Focus 2): 20 `show` calls with increasing `compareRevision` on 2 MB JSON records, then await → view revision is the 20th; after `stop()` `COMPARE` count is 0.
  - `not-kept payload is declined with the reason`.
  - `JSON over the format budget falls back to raw and is declined for line length` (Review Focus 3): with `RuntimeLimits(formatBudgetBytes = 1_000)` and two 20,000-byte single-line JSON records → `Declined("a single line is longer than 10,000 characters")`.
  - In `DiffTextTest`: `render` of a two-hunk result equals the expected multiline string exactly.
- [ ] **Step 2:** Run `./gradlew test --tests '*CompareJobsTest*' --tests '*DiffTextTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** `CompareJobs`, `CompareView` and `DiffText`, and wire `compareJobs` in `AppGraph`.
- [ ] **Step 4:** Run the two test classes. Expected: PASS.
- [ ] **Step 5: Commit:** `git commit -m "feat(compare): cancellable compare jobs with ledger holds"`

---

### Task 4: Changes view and base slot (mockup, spec, UI)

The look was approved in the visual companion on 2026-11-28 (`.superpowers/brainstorm/*/content/diff-layout.html`, unified layout). This task writes it into the mockup and the spec and implements it.

**Files:**
- Modify: `mockup/layout-mockup.html` (Raw · Formatted · Changes switch, diff rows, base slot, predecessor marker, "Compare with…" on history entries, base banner text), `mqtt-discover-design-spec.md` §14 (Inspect bullet)
- Modify: `src/main/kotlin/app/mqttdiscover/payload/PayloadView.kt` (`ViewMode` gains `CHANGES`; `PayloadJobs.show` with `CHANGES` publishes `PayloadView.None` and releases its formatted copy), `src/main/kotlin/app/mqttdiscover/ui/inspect/InspectPane.kt`, `src/main/kotlin/app/mqttdiscover/ui/inspect/HistoryColumn.kt`, `src/main/kotlin/app/mqttdiscover/ui/App.kt`
- Create: `src/main/kotlin/app/mqttdiscover/ui/inspect/DiffViewer.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/inspect/ChangesViewUiTest.kt`

**Interfaces:**
- Consumes: `CompareJobs`, `CompareView`, `DiffText` (Task 3); `SelectionSnapshot.base`, `previousReceiveId`, `compareWith`, `compareRevision`; `StateOwner.setBase/clearBase` (Task 2); `PaintedRowText`.
- Produces: `InspectActions` gains `fun setBase(id: Long)`, `fun clearBase()`, `fun copyDiff()`.
- Behavior (design §5):
  - The switch reads **Raw · Formatted · Changes**. In Changes, the find field and Copy all are hidden; **Copy diff** is shown (enabled for `Ready`). The toolbar info reads `vs previous · HH:MM:SS → HH:MM:SS · N lines changed` or `vs base · …`, plus "· JSON formatted" when `formattedJson`.
  - `DiffViewer` is a `LazyColumn` of painted rows: a gutter with the line number (left for `REMOVED`, right otherwise), a marker column `−`/`+`/blank, row background `Tokens.err`/`Tokens.ok` at low alpha (add tokens `diffRemovedBg`, `diffAddedBg` to `Tokens`), and `GAP` rows as "… N unchanged lines …" in `Tokens.faint`. When truncated, a notice line above it says "Showing the first N changes."
  - History column: a secondary-click menu on each entry with **Compare with…**; when the base is set, a fixed **Base · pinned** slot above the list shows time, size, "no longer in history" when evicted, and **Clear base**; the entry with `previousReceiveId` gets a 3 dp left bar in `Tokens.muted`.
  - The pin banner reads "Comparing with base from HH:MM:SS · …" while a base is set in the Changes view; the rest of the banner is unchanged.
  - `App.kt`: when `viewMode == CHANGES`, launch `compareJobs.show(inspected.shown, inspected.compareWith, if (inspected.base != null) BASE else PREVIOUS, inspected.compareRevision)`; leaving `CHANGES` or changing path calls `compareJobs.stop()`. Copy diff copies `DiffText.render` on `Dispatchers.IO` with the notice "Diff copied."

- [ ] **Step 1:** Update the mockup and spec §14 to match the approved companion screen. Show the user the updated mockup (no new decisions; this is the approved look).
- [ ] **Step 2: Write the failing UI tests** in `ChangesViewUiTest` (`runComposeUiTest`, like `InspectPaneUiTest`):
  - `changes view shows removed and added rows and the info line` for a `Ready` view.
  - `no predecessor shows its message`; `same as base shows its message`; `declined shows the reason`.
  - `base slot shows and Clear base calls clearBase`.
  - `compare with on a history entry calls setBase with its id`.
- [ ] **Step 3:** Run `./gradlew test --tests '*ChangesViewUiTest*'`. Expected: FAIL.
- [ ] **Step 4: Implement** the view, history column changes and the App wiring.
- [ ] **Step 5:** Run `./gradlew test`. Expected: PASS (if the `UiBridgeTest` 50 ms timing test fails, rerun it once before treating it as a regression).
- [ ] **Step 6: Commit:** `git commit -m "feat(ui): changes view with diff to previous and a held base"`

---

### Task 5: JSON Lines exporter

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/runtime/HistoryStore.kt` (`fun recordsUnder(path: String): List<MessageRecord>`, oldest first, topic `== path` or starting with `"$path/"`)
- Create: `src/main/kotlin/app/mqttdiscover/export/ExportModel.kt`, `src/main/kotlin/app/mqttdiscover/export/JsonLinesExporter.kt`, `src/main/kotlin/app/mqttdiscover/export/ExportNames.kt`
- Test: `src/test/kotlin/app/mqttdiscover/export/JsonLinesExporterTest.kt`, `src/test/kotlin/app/mqttdiscover/export/ExportNamesTest.kt`, `src/test/kotlin/app/mqttdiscover/runtime/HistoryStoreTest.kt` (extend)

**Interfaces:**
- Consumes: `StateOwner.withState`, `HistoryStore.forTopic`, `Holder.EXPORT`, `StatusCounters`, `BuildInfo.version`, `EnvironmentProfile` fields, `SubscriptionSpec.filter`.
- Produces:
  - `sealed interface ExportScope { val path: String; data class Topic(override val path: String) : ExportScope; data class Subtree(override val path: String) : ExportScope }`
  - `enum class ExportMode { SCRIPTS, SHARING }`
  - `data class ExportSource(val profileName: String, val host: String, val port: Int, val transport: Transport, val security: SecurityMode, val mqttVersion: MqttVersion, val subscriptions: List<String>)` with `companion fun of(profile: EnvironmentProfile): ExportSource` (no client ID, username or file paths).
  - `data class ExportRequest(val scope: ExportScope, val mode: ExportMode, val destination: Path, val source: ExportSource?, val gaps: StatusCounters?)`: `source` and `gaps` are required for `SHARING`.
  - `sealed interface ExportProgress { data class Running(val written: Int, val total: Int); data class Done(val path: Path, val records: Int, val payloadsUnavailable: Int); data class Failed(val path: Path, val message: String); data class Cancelled(val path: Path); data class NothingToExport(val path: String) }`
  - `class ExportJob { val progress: StateFlow<ExportProgress>; fun cancel() }`
  - `class JsonLinesExporter(owner: StateOwner, scope: CoroutineScope, io: CoroutineDispatcher = Dispatchers.IO, clock: Clock = Clock.systemUTC(), open: (Path) -> OutputStream = { Files.newOutputStream(it, CREATE_NEW, WRITE) }) { fun start(request: ExportRequest): ExportJob }`
  - `object ExportNames { fun defaultFileName(scope: ExportScope, mode: ExportMode, profileName: String?, now: Instant): String }`: topic `/` → `_`, characters `<>:"\|?*` and control characters → `_`, then `-yyyy-MM-dd'T'HH-mm'Z'` (UTC) and `.jsonl`; in `SHARING` mode prefixed with the sanitized profile name and `-`.
- Line format (one object per line, `\n`-terminated, UTF-8):
  - message: `{"kind":"message","topic","receivedAt" (ISO-8601 UTC),"qos" (0|1|2),"retain","payloadSize","payloadRetained","payloadEncoding":"utf8"|"base64"|null,"payload":string|null,"propertiesRetained":true|false|null,"properties":{"contentType","payloadFormat":"unspecified"|"utf8"|null,"messageExpirySeconds","responseTopic","correlationDataBase64","userProperties":[{"name","value"}]}|null}`. `propertiesRetained` is `null` for MQTT 3.1.1 records (`PropertyRetention.NOT_APPLICABLE`), `false` when dropped (D24). Valid UTF-8 is written with `writeUTF8String`, anything else with `writeBinary` (Base64); never decode into a String for 25 MB payloads.
  - header (SHARING only, first line): `{"kind":"header","format":"mqtt-discover-export","formatVersion":1,"appVersion","source":{"profile","host","port","transport":"tcp"|"websocket","webSocketPath"?,"security":"none"|"tls"|"mtls","mqttVersion":"5"|"3.1.1","subscriptions":[…]},"scope":{"kind":"topic"|"subtree","path"},"records","oldestReceivedAt","newestReceivedAt","exportedAt","gaps":{"countedSince":"session start or last clear","historyEvictions","ingressLoss","payloadsRejected","untrackedDeliveries","countsIncompleteSince"}}`
- Rules: the snapshot (record list plus `retainRecord(…, EXPORT)` for each) happens in one `withState` call; holds are released in `finally` under `NonCancellable`. Write to `<destination>.part` and move it with `ATOMIC_MOVE` + `REPLACE_EXISTING` (fall back to `REPLACE_EXISTING` on `AtomicMoveNotSupportedException`); on failure or cancel, delete the `.part` file. Log the scope path, the record count and the outcome only.

- [ ] **Step 1: Write the failing tests:**
  - `HistoryStoreTest`: `recordsUnder excludes prefix siblings` (Review Focus 5): records on `a/b`, `a/b/c`, `a/bc` → `recordsUnder("a/b")` returns the first two, oldest first.
  - `JsonLinesExporterTest`:
    - `every line parses and scripts mode has no header`: three records → three lines, each with `kind == "message"`.
    - `sharing mode writes one header first with source, scope, counts and gaps`, and `header never contains the client id`: build the source from a profile with `clientId = "secret-client-42"` and `username = "user-7"`; the file contains neither string.
    - `duplicate user properties are kept in order`.
    - `binary payload is base64 and utf8 payload is text`; `empty payload is an empty utf8 string`.
    - `payload not kept is marked payloadRetained false with null payload`, and `Done.payloadsUnavailable` counts it.
    - `dropped properties write propertiesRetained false`.
    - `full disk fails and leaves no file`: `open` returns a stream that throws `IOException("No space left on device")` after 1 KB → `Failed` with "No space left on device", neither the destination nor `.part` exists.
    - `unwritable directory fails and leaves no file` (read-only temp directory; skip on Windows with `assumeFalse` if the ACL can't be set).
    - `cancel leaves no file`: a slow `open` stream, `cancel()` after the first line → `Cancelled`, no files.
    - `empty scope reports nothing to export and writes no file`.
    - `records stay held as EXPORT until the write ends and are released after`.
  - `ExportNamesTest`: `plant/line-2/press` at `2026-11-28T10:44:00Z` → `plant_line-2_press-2026-11-28T10-44Z.jsonl`; SHARING with profile `staging` → `staging-plant_line-2_press-2026-11-28T10-44Z.jsonl`; a topic with `:` and `?` is sanitized.
- [ ] **Step 2:** Run `./gradlew test --tests '*JsonLinesExporterTest*' --tests '*ExportNamesTest*' --tests '*HistoryStoreTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** `recordsUnder`, the model, `ExportNames` and `JsonLinesExporter` with a Jackson `JsonGenerator` per line on the `open` stream (buffered).
- [ ] **Step 4:** Run the same tests. Expected: PASS. Run `./gradlew test --tests '*LoggingTest*'`. Expected: PASS.
- [ ] **Step 5: Commit:** `git commit -m "feat(export): JSON Lines export with optional sharing header"`

---

### Task 6: Export dialog (agree first)

**Files:**
- Modify: `mockup/layout-mockup.html`, `mqtt-discover-design-spec.md` §14
- Create: `src/main/kotlin/app/mqttdiscover/ui/export/ExportController.kt`, `src/main/kotlin/app/mqttdiscover/ui/export/ExportDialog.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/inspect/InspectPane.kt` ("Export…" in the header), `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt` and `TreeActions.kt` ("Export subtree…" in the context menu, enabled for a single selected path), `src/main/kotlin/app/mqttdiscover/ui/App.kt`, `src/main/kotlin/app/mqttdiscover/AppGraph.kt` (`val exporter = JsonLinesExporter(stateOwner, appScope)`)
- Test: `src/test/kotlin/app/mqttdiscover/ui/export/ExportControllerTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/export/ExportDialogUiTest.kt`

**Interfaces:**
- Consumes: `JsonLinesExporter`, `ExportRequest`, `ExportProgress`, `ExportNames`, `ExportSource.of` (Task 5); the active profile and `uiBridge.revisions.value.status` in `App.kt`.
- Produces: `class ExportController(exporter: JsonLinesExporter, scope: CoroutineScope, chooseFile: suspend (suggested: String) -> Path?) { val state: StateFlow<ExportUiState>; fun open(scope: ExportScope); fun start(mode: ExportMode, source: ExportSource?, gaps: StatusCounters?); fun cancel(); fun dismiss() }`. The native save dialog is `java.awt.FileDialog(…, FileDialog.SAVE)`, as `App.kt` already does for certificate files with `LOAD`.

- [ ] **Step 1: STOP: mock and agree.** Add the export dialog to the mockup: scope line (topic or subtree path and record count), the two modes ("For scripts", "For sharing (Jira)") with a one-line explanation each, Choose file… → save dialog, the progress line with Cancel, and the result copy from Global Constraints. Show it to the user and wait for agreement; record the agreed layout in spec §14 and the decision log (amend D33).
- [ ] **Step 2: Write the failing tests:** `ExportControllerTest`: a chosen file starts the job with the suggested name from `ExportNames`; a cancelled save dialog starts nothing; Cancel cancels the job; Done/Failed/Cancelled map to the copy in Global Constraints. `ExportDialogUiTest`: the mode choice and its explanations render; Running shows Cancel; Done shows the result line.
- [ ] **Step 3:** Run `./gradlew test --tests '*Export*'`. Expected: FAIL.
- [ ] **Step 4: Implement** the controller, dialog and entry points as agreed.
- [ ] **Step 5:** Run `./gradlew check`. Expected: PASS.
- [ ] **Step 6: Commit:** `git commit -m "feat(ui): export dialog for topics and subtrees"`

---

### Task 7: Wiki update

**Files:**
- Modify: `openwiki/**` (generated)

- [ ] **Step 1:** With tasks 1–6 committed, follow the `openwiki` skill and call `openwiki_begin` with mode `update`. If it returns `noop`, record that and skip to the commit. Otherwise, plan pages for the diff engine and compare jobs, the Changes view and base, and JSON Lines export; update quickstart if pages are added.
- [ ] **Step 2:** Run the page loop, then `openwiki_finish`. Expected: `complete`.
- [ ] **Step 3: Commit:** `git commit -m "docs: wiki update for diff and export"`

---

### Task 8: Slice 5 exit gate

- [ ] **Step 1:** Run `./gradlew check integrationTest`. Expected: PASS; count results from `build/test-results/test/*.xml` and quote any failure in full.
- [ ] **Step 2:** Run `./gradlew loadBurst` and compare callback-to-display lag and peak RSS with the last entry in `docs/evidence/release-gates.md` (Changes view closed: the slice must not cost the ingest path anything). Then run `./gradlew viewerProbe` with the Changes view on a 2 MB JSON pair if the probe supports it; otherwise note that it doesn't.
- [ ] **Step 3:** Manual checks for the user on Linux and Windows (the agent does not drive the GUI): step through a JSON topic's history in Changes, set a base, let it fall out of history, clear it; export a subtree in both modes and run `jq 'select(.kind == "message") | .topic'` on the file; cancel an export of a large subtree. Record results in `docs/evidence/slice-5.md` (new file).
- [ ] **Step 4:** Update the master status board (slice 5 → Done, or "Implemented; manual checks open"), add any new decisions, and commit: `git commit -m "docs: slice 5 evidence and status"`
