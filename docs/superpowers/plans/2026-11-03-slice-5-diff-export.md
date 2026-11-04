# Slice 5 — Optional Comparison and Export — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`.

**Goal:** Two optional follow-up features: compare two retained runtime records as text (optionally formatted as JSON first), and export a bounded snapshot of runtime records to JSON Lines.

**Architecture:** Comparison runs as a cancellable `PayloadJobs`-style job on the worker dispatcher. It uses the formatter from slice 3 and a line diff with input and output budgets. Export takes a snapshot of record references on the state-owner thread, then writes on `Dispatchers.IO` to a temp file that is moved atomically into place. Both keep their payloads pinned in the ledger while they run.

**Tech Stack:** `io.github.java-diff-utils:java-diff-utils` (pinned latest stable), Jackson streaming generator.

**Spec:** §5 (Optional comparison and export), §9 (slice 5), §13 (FR-11, FR-12), §15 (Compare/Export commands).

## Global Constraints

- Comparison and export are explicit user actions and never automatic (§5, §8).
- Diff is text comparison, optionally after JSON formatting. Semantic JSON comparison is out of scope (§5).
- Bound CPU and output size and allow cancellation. Explain any resource limit (§5).
- Export is a bounded snapshot to a user-chosen destination. It reports completion, failure and unavailable data, and it never enables persistence or auto-load (§5, §16).
- New UI must be agreed with the user in the mockup before it is implemented (master §2 step 6).

## Review Focus

1. **Comparing a record that is evicted while the diff runs**: both records are pinned for the duration of the job, so the result stays valid. Test is in task 1.
2. **Comparing two 25 MB single-line payloads**: raw line diff is meaningless here. The budget declines with an explanation, or the user is offered formatted comparison. Nothing hangs. Test is in task 1.
3. **Exporting to a destination that fills up or isn't writable**: the partial temp file is removed and the error says what happened. Test is in task 3.
4. **Exporting records whose payload was not retained or is binary**: the payload is written with `payloadRetained=false` or as Base64, never as corrupted text. Test is in task 3.
5. **Cancelling an export halfway**: no partial file is left at the destination. Test is in task 3.

---

### Task 1: Diff engine with budgets

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/compare/{TextDiff,DiffResult}.kt`
- Test: `src/test/kotlin/app/mqttdiscover/compare/TextDiffTest.kt`

**Interfaces:**
- Consumes: `ByteSource`, `JsonStreamFormatter`, `PayloadLedger` (`PINNED` holds via `StateOwner.withState`).
- Produces: `object TextDiff { fun compare(left: ByteSource, right: ByteSource, mode: DiffMode, limits: DiffLimits = DiffLimits(), isActive: () -> Boolean): DiffResult }`, `enum class DiffMode { RAW, FORMATTED_JSON }`, `data class DiffLimits(val maxLinesPerSide: Int = 50_000, val maxBytesPerSide: Int = 16_000_000, val maxOutputRows: Int = 20_000, val maxLineLength: Int = 10_000)`, `sealed interface DiffResult { data class Rows(val rows: List<DiffRow>, val truncated: Boolean, val identical: Boolean); data class Declined(val reason: String); data object Cancelled }`, `data class DiffRow(val kind: DiffKind, val leftLine: Int?, val rightLine: Int?, val text: String)`, `enum class DiffKind { SAME, ADDED, REMOVED, CONTEXT_GAP }`.
- Declined copy: "Comparison isn’t available: {reason}. Try Formatted JSON or smaller messages." The reasons are "each side is limited to 50,000 lines", "each side is limited to 16.0 MB" and "a single line is longer than 10,000 characters".

- [ ] **Step 1: Write the failing tests:** identical inputs give `identical = true`; a changed JSON value in formatted mode gives exactly one `REMOVED` and one `ADDED` row; two single-line 25 MB inputs in raw mode are `Declined` with the line-length reason (Review Focus 2); output above `maxOutputRows` is `truncated`; cancellation; three lines of context with `CONTEXT_GAP` between hunks.
- [ ] **Step 2:** Run `./gradlew test --tests '*TextDiffTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with `DiffUtils.diff` on decoded lines after the budget checks. Run `isActive` before and after the diff call (the library is not interruptible, so the input budgets bound its runtime).
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(compare): budgeted text diff"`

---

### Task 2: Compare UI (agree first)

**Files:**
- Modify: `mockup/layout-mockup.html` (compare view), `mqtt-discover-design-spec.md` §14
- Create: `src/main/kotlin/app/mqttdiscover/ui/compare/{CompareController,ComparePane}.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/compare/CompareControllerTest.kt`

- [ ] **Step 1:** Extend the mockup with how two history entries are chosen (for example a "Compare with…" action on a history entry), where the comparison shows (a third tab or a split in Inspect), and the copy. Review it with the user and record the agreed layout in spec §14.
- [ ] **Step 2: Write the failing tests** for `CompareController`: both records pinned during the job and released afterwards (Review Focus 1); a new comparison cancels the running one; a stale result is discarded.
- [ ] **Step 3:** Run the tests. Expected: FAIL.
- [ ] **Step 4:** Implement the controller and the agreed UI.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `git commit -m "feat(ui): compare two history entries"`

---

### Task 3: JSON Lines export

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/export/{ExportScope,JsonLinesExporter}.kt`
- Test: `src/test/kotlin/app/mqttdiscover/export/JsonLinesExporterTest.kt`

**Interfaces:**
- Produces: `sealed interface ExportScope { data class Topic(val path: String); data class Subtree(val path: String); data object AllHistory }`, `class JsonLinesExporter(owner: StateOwner, scope: CoroutineScope) { fun start(what: ExportScope, destination: Path): ExportJob }`, `class ExportJob { val progress: StateFlow<ExportProgress>; fun cancel() }`, `sealed interface ExportProgress { data class Running(val written: Int, val total: Int); data class Done(val path: Path, val records: Int, val payloadsUnavailable: Int); data class Failed(val message: String); data object Cancelled }`.
- Line format, one JSON object per record: `{"topic","receivedAt" (ISO-8601 UTC),"qos","retain","payloadSize","payloadRetained","payloadEncoding":"utf8"|"base64"|null,"payload","properties":{"contentType","payloadFormat","messageExpirySeconds","responseTopic","correlationDataBase64","userProperties":[{"name","value"}]}|null}`. A payload that is not valid UTF-8 is written as Base64.
- Done copy: "Exported N records to {file}." plus, if any, " N payloads were no longer available and are marked payloadRetained=false." Failed copy: "Export failed: {reason}. Nothing was written to {file}."

- [ ] **Step 1: Write the failing tests:** round-trip parse of every line; duplicate user properties kept in order; binary payload as Base64 (Review Focus 4); not-retained payload marked; an unwritable or full destination fails and leaves no file (Review Focus 3, using a read-only temp dir and a fake `FileSystem` that throws "No space left on device"); cancel leaves no file (Review Focus 5); the snapshot is taken in a single `withState` call and records stay pinned until the write ends.
- [ ] **Step 2:** Run `./gradlew test --tests '*JsonLinesExporterTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. Write `<destination>.part`, then `ATOMIC_MOVE`; delete the `.part` file on failure or cancel.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(export): bounded JSON Lines export"`

---

### Task 4: Export UI (agree first)

**Files:**
- Modify: `mockup/layout-mockup.html`, `mqtt-discover-design-spec.md` §14
- Create: `src/main/kotlin/app/mqttdiscover/ui/export/ExportDialog.kt`

- [ ] **Step 1:** Mock where export starts (for example "Export…" in the Inspect header and the tree context) and how scope, destination (native save dialog), progress, cancel and the result copy look. Agree on it with the user and record it in spec §14.
- [ ] **Step 2:** Implement the agreed UI on top of `JsonLinesExporter`. Add a UI test for progress → Done copy and for Cancel.
- [ ] **Step 3:** Run `./gradlew test`. Expected: PASS.
- [ ] **Step 4:** Commit: `git commit -m "feat(ui): export dialog"`

---

### Task 5: Wiki update

**Files:**
- Modify: `openwiki/**` (generated)

- [ ] **Step 1:** With tasks 1–4 committed, follow the `openwiki` skill and call `openwiki_begin` with mode `update`. If it returns `noop`, record that and skip to the commit. Otherwise, plan pages for the diff engine and budgets, and for JSON Lines export and its UI; update quickstart, because pages are added.
- [ ] **Step 2:** Run the page loop, then `openwiki_finish`. Expected: `complete`.
- [ ] **Step 3:** Commit: `git commit -m "docs: wiki update for diff and export"`

---

### Task 6: Slice 5 exit gate

- [ ] **Step 1:** Run `./gradlew test integrationTest`. Expected: PASS.
- [ ] **Step 2:** On Linux and Windows: compare two history entries of a JSON topic in both modes, cancel a large comparison, export a subtree, then open the file and check the line count and a Base64 record. Record the results in `docs/evidence/slice-5.md`.
- [ ] **Step 3:** Update the master status board (slice 5 → Done) and commit: `git commit -m "docs: slice 5 evidence and status"`
