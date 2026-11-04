# Slice 3 — History, Large-Payload Inspection, Publisher — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`.

**Goal:** The first usable release. You can inspect any exact topic and its bounded history, view payloads up to 25 MB as raw or formatted JSON with find, and copy, edit and publish messages, including MQTT 5 properties and clearing a retained message.

**Architecture:** `HistoryStore` and `PayloadLedger` live on the state-owner thread. They share immutable `MessageRecord`s and account for each `Payload` once. A `MemoryGovernor` admits new payloads in this order: evict the oldest unpinned history, then drop the least-recently-active latest payloads, then reject. Each step has its own counter. Selection and pinning are state-owner commands, and the `UiRevision` carries a `SelectionSnapshot`. `PayloadJobs` runs `RowIndex`, `JsonStreamFormatter` and `PayloadSearch` as cancellable jobs on two worker threads and discards stale results by selection revision. The publisher validates in the background, captures an immutable request plus the connection generation at Send, and reports outcomes honestly.

**Tech Stack:** Jackson `jackson-core` streaming, Compose `LazyColumn`, AWT clipboard, HiveMQ MQTT client publish API, Testcontainers HiveMQ.

**Spec:** §5 (Message details and history, Publisher, MQTT 5 properties, Copy from incoming, Empty payloads and retained-message clearing, Dispatch and feedback), §6 (Capacity and overload, Four-gigabyte memory envelope), §9 acceptance checks for history, large messages, properties and retained clear, §14 (Agreed layout: Inspect, Payload viewer, Publish), §15 (Receive algorithm step 3, Connection lifecycle: Send rules).

## Global Constraints

- One shared immutable payload per record. A payload referenced from several places is counted once. Pinned, draft, latest and formatted copies are all counted (§5, §6).
- History is bounded globally by both count (`historyMaxCount`) and bytes (`payloadBudgetBytes`, shared with latest/pinned/draft). Eviction never lowers the cumulative message counters (§5).
- History eviction, latest-payload drop, payload rejection and ingress loss are four different counters with four different labels (§9 "distinct visible outcomes").
- The original payload bytes are never modified. Formatting produces a separate representation (§5).
- Payloads above `editLimitBytes` (1,000,000) are view-only and are published byte-for-byte unmodified (§2, §5).
- Parsing, formatting, searching, row indexing, validation and serialization never run on the UI thread. A stale result never overwrites a newer selection (§5).
- An empty payload is exactly 0 bytes and skips JSON validation (§5).
- Copy-to-publisher turns retain off, keeps duplicate User Properties in order, and keeps Correlation Data bytes exactly (§5).
- Send captures an immutable request and the generation, and never reroutes to another environment. There is no application-level resend (§5, §15).
- MQTT 3.1.1 disables the property controls. Properties are never silently dropped (§5).

## Review Focus

1. **Copying a payload of 1 MB or less that is not valid UTF-8** into the publisher: it must be sent byte-exact and must not be editable as text. Proposed copy: "This payload isn’t valid UTF-8 text, so it can’t be edited. It is sent unmodified." This copy is not in the mockup; confirm it with the user in task 12. Test is in task 9.
2. **Rapid re-selection** (10 selections within 1 s while a 25 MB row index is being built): only the last selection's result appears, the earlier jobs are cancelled, and memory does not grow. Test is in task 6.
3. **Full budget when a 25 MB message arrives**: unpinned history is evicted until the payload fits, and the eviction counter rises. The 25 MB payload is rejected only when pinned, draft and latest payloads alone exceed the budget. Test is in task 1.
4. **JSON with duplicate keys, very large numbers (`1e400`, `12345678901234567890123`) or deep nesting (10,000 levels)**: the formatted view keeps keys and numbers lexically, and deep nesting falls back to raw with a notice instead of a stack overflow. Test is in task 4.
5. **Switching profile with a draft open, or during a send**: the draft is discarded with the workspace and an in-flight send reports "Outcome unknown…". Nothing reaches the new environment. Test is in task 10.

---

### Task 0: Slice 2 carry-over (found by the user on a real broker; memory provider by user decision)

**Files:**
- Modify: `src/main/kotlin/app/mqttexplorer/ui/tree/TreePane.kt` (pane summary), `src/main/kotlin/app/mqttexplorer/runtime/PreviewText.kt` (whitespace), `src/main/kotlin/app/mqttexplorer/diag/ProcessMemory.kt`, `gradle/libs.versions.toml`, `build.gradle.kts`
- Test: `src/test/kotlin/app/mqttexplorer/ui/tree/TreePaneUiTest.kt`, `src/test/kotlin/app/mqttexplorer/runtime/PreviewTextTest.kt`, `src/test/kotlin/app/mqttexplorer/diag/ProcessMemoryTest.kt`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `summary uses singular for one`()   // totalTopics=1,totalMessages=1 → "1 topic · 1 message"; 0 → "0 topics · 0 messages"; 2 → "2 topics · 2 messages"
@Test fun `whitespace runs collapse to one space`()   // "{\n    \"test\":123456\n}" → "{ \"test\":123456 }"; "a\t\t b" → "a b"; leading/trailing whitespace trimmed
```

- [ ] **Step 2:** Run both tests. Expected: FAIL. The screenshot showed "1 topics · 1 messages" and `{   "test":123456 }`.
- [ ] **Step 3:** Implement.
  - In the preview, collapse every run of `\n`, `\r`, `\t` and space into one space before applying the 140-char cut, so the cut counts visible characters.
  - Trim the ends of the preview.
  - Do not change the decoded bytes window (2,048).
- [ ] **Step 4:** Run the tests, then the full `./gradlew test`. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "fix(ui): singular counts and compact preview whitespace"`
- [ ] **Step 6: Replace the hand-written Windows memory binding with OSHI (user decision).**
  - Dependencies: add `com.github.oshi:oshi-core` 6.8.0 (re-check that it is still the latest on Maven Central) to `libs.versions.toml` and `build.gradle.kts`. Remove `jna-platform`; OSHI brings its own JNA.
  - `ProcessMemory.residentBytes()` becomes one OSHI call: `SystemInfo().operatingSystem.currentProcess.residentSetSize`. Create `SystemInfo` once and keep it. Return `null` when OSHI reports `0` (not available).
  - Delete the `/proc` parsing, the `PsapiMemory` interface, `ProcessMemoryCounters` and the `parses VmRSS in kB` test.
  - Keep `resident bytes is plausible` (Linux and Windows). Add `resident bytes match proc VmRSS on Linux` (`@EnabledOnOs(OS.LINUX)`): the value is within 10% of `VmRSS` read in the test.
  - Run the tests and the full `./gradlew test integrationTest`. Expected: PASS.
  - Commit: `git commit -m "refactor(diag): resident memory via OSHI"`
  - On the master board, update D11 to "Resident memory via OSHI `OSProcess.residentSetSize` (Linux, Windows); replaces the hand-written psapi binding".
  - The Windows check stays open for the user: run `./gradlew test --tests '*ProcessMemoryTest*'` on Windows.

---

### Task 1: Payload ledger, history store, memory governor

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/{PayloadLedger,HistoryStore,MemoryGovernor}.kt`
- Modify: `StateOwner.kt` (call `governor.admit` before `index.apply`; add `history`/`ledger` to `StateAccess`), `TopicIndex.kt` (release the previous latest payload through the ledger), `UiBridge.kt` (fill the history fields of `StatusCounters`), `StatusCounters.kt` (add `val latestPayloadsDropped: Long = 0`), `StatusStrip.kt` (show "Latest payloads dropped N" only when non-zero)
- Test: `src/test/kotlin/app/mqttexplorer/runtime/{PayloadLedgerTest,HistoryStoreTest,MemoryGovernorTest}.kt`

**Interfaces:**
- Produces:
  - `enum class Holder { HISTORY, LATEST, PINNED, DRAFT, FORMATTED }`
  - `class PayloadLedger(val budgetBytes: Long) { fun retain(p: Payload, h: Holder); fun release(p: Payload, h: Holder); val usedBytes: Long; fun bytesHeldOnlyBy(h: Holder): Long }`. It uses identity-keyed reference counts, and `usedBytes` counts each distinct payload once.
  - `class HistoryStore(limits: RuntimeLimits, ledger: PayloadLedger) { fun add(r: MessageRecord); fun forTopic(topic: String): List<MessageRecord>; fun evictOldestUnpinned(): Boolean; fun pin(r: MessageRecord); fun unpin(r: MessageRecord); val count: Int; val bytes: Long; val oldestAt: Instant?; val evicted: Long }`. `forTopic` returns newest first, and the per-topic lists reference the same record objects as the global FIFO.
  - `class MemoryGovernor(ledger, history, index) { fun admit(r: MessageRecord): MessageRecord; val latestPayloadsDropped: Long; val payloadsRejected: Long }`. It returns `r`, or a copy with `payload = null` when rejected.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `shared payload is counted once`() { l.retain(p100, HISTORY); l.retain(p100, LATEST); assertEquals(100, l.usedBytes); l.release(p100, HISTORY); assertEquals(100, l.usedBytes); l.release(p100, LATEST); assertEquals(0, l.usedBytes) }
@Test fun `history evicts oldest by count and keeps cumulative counters`()   // historyMaxCount=3, 5 adds → count 3, evicted 2; TopicIndex messageCount still 5
@Test fun `per-topic history is newest first and shares instances`()
@Test fun `pinned record survives eviction and stays counted`()
@Test fun `governor evicts unpinned history before rejecting a 25 MB payload`()   // Review Focus 3
@Test fun `governor drops least-recently-active latest payloads before rejecting, keeping metadata`()
@Test fun `governor rejects when pinned and draft bytes alone exceed budget`()
```

- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.runtime.*Ledger* app.mqttexplorer.runtime.*History* app.mqttexplorer.runtime.*Governor*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. The history keeps a global `ArrayDeque<MessageRecord>` and a `HashMap<String, ArrayDeque<MessageRecord>>`. When a latest payload is dropped, `TopicNode.latest` is replaced by a copy with `payload = null`, so the preview becomes `NotRetained`.
- [ ] **Step 4:** Run the tests, then the full `./gradlew test`. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): bounded history with shared payload accounting"`

---

### Task 2: Selection, pinning and follow-latest

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/Selection.kt`
- Modify: `StateOwner.kt` (commands), `UiRevision.kt` (add `val selection: SelectionSnapshot?`), `UiBridge.kt`
- Test: `src/test/kotlin/app/mqttexplorer/runtime/SelectionTest.kt`

**Interfaces:**
- Produces: `StateOwner.select(path: String?)`, `StateOwner.pin(receiveId: Long)`, `StateOwner.followLatest()`. `data class SelectionSnapshot(val path: String, val selectionRevision: Long, val shown: MessageRecord?, val pinned: Boolean, val pinnedStillInHistory: Boolean, val newerSincePinned: Int, val history: List<HistoryEntry>, val historyOldestAt: Instant?, val isStructural: Boolean, val descendantTopics: Int, val messages: Long)`, `data class HistoryEntry(val receiveId: Long, val receivedAt: Instant, val size: Int, val retain: Boolean)`. `selectionRevision` increments whenever `shown` changes.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `following latest updates shown record and revision`()
@Test fun `pinning keeps shown stable while newer messages arrive and counts them`()
@Test fun `pinned record evicted from history stays shown with pinnedStillInHistory=false`()
@Test fun `selecting another topic unpins and releases the PINNED hold`()
@Test fun `structural node selection has no shown record`()
@Test fun `workspace reset clears selection`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*SelectionTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement on the state owner, with the pin holding a ledger `PINNED` reference.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): stable selection with pinning"`

---

### Task 3: Row index for the payload viewer

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/payload/RowIndex.kt`, `src/main/kotlin/app/mqttexplorer/core/ByteArraySource.kt`
- Test: `src/test/kotlin/app/mqttexplorer/payload/RowIndexTest.kt`

**Interfaces:**
- Consumes: `core.ByteSource` (master §4; `Payload` implements it since slice 1).
- Produces: `class ByteArraySource(bytes: ByteArray): ByteSource` (in `core`). `class RowIndex(val rowStarts: IntArray, val lineOfRow: IntArray, val inJsonStringAtRowStart: BitSet, val lineCount: Int)` with `val rowCount: Int`, `fun rowText(src: ByteSource, row: Int): String` (strips the trailing `\n`/`\r\n`; invalid bytes become U+FFFD), and `companion object { fun build(src: ByteSource, wrapColumns: Int, isActive: () -> Boolean): RowIndex? }` (`null` when cancelled).

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `wraps a single minified line at 100 code points`() { val idx = RowIndex.build(src("x".repeat(250)), 100) { true }!!; assertEquals(3, idx.rowCount); assertEquals(1, idx.lineCount); assertEquals(intArrayOf(0, 100, 200).toList(), idx.rowStarts.toList()) }
@Test fun `never splits a multi-byte code point`()   // "ä".repeat(150) → rowStarts [0, 200]
@Test fun `newline and CRLF end rows and lines`()
@Test fun `tracks whether a row starts inside a JSON string`()
@Test fun `cancellation returns null`()
@Test fun `25 MB minified JSON indexes in under 3 s`()   // 250_000 rows
```

- [ ] **Step 2:** Run `./gradlew test --tests '*RowIndexTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement as one linear pass over the bytes. Count code points (a UTF-8 lead byte is a byte that is not `10xxxxxx`), start a new row at `wrapColumns` or after `\n`, and track the JSON string state (`"` toggles, `\` skips the next byte). Check `isActive()` every 64 KiB.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(payload): row index with code-point wrapping"`

---

### Task 4: Streaming JSON formatter

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/payload/JsonStreamFormatter.kt`
- Test: `src/test/kotlin/app/mqttexplorer/payload/JsonStreamFormatterTest.kt`

**Interfaces:**
- Produces: `object JsonStreamFormatter { fun format(src: ByteSource, budgetBytes: Int, isActive: () -> Boolean): FormatResult }`, `sealed interface FormatResult { data class Formatted(val output: ByteArraySource); data class TooLarge(val size: Int, val budget: Int); data class Invalid(val message: String, val byteOffset: Long); data object Cancelled }`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `pretty prints with two-space indent`() { assertEquals("{\n  \"t\": 70.2,\n  \"a\": [\n    1,\n    2\n  ]\n}", fmt("""{"t":70.2,"a":[1,2]}""")) }
@Test fun `keeps duplicate keys and number lexemes`() { val out = fmt("""{"a":1,"a":1e400,"b":12345678901234567890123}"""); assertTrue(out.contains("\"a\": 1,") && out.contains("1e400") && out.contains("12345678901234567890123")) }
@Test fun `deep nesting returns Invalid instead of overflowing`()   // 10_000 × "[" … "]"
@Test fun `over budget returns TooLarge without parsing`()
@Test fun `invalid json reports offset`()   // "mps=1.2" → Invalid at offset 0
@Test fun `empty input is Invalid with message`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*JsonStreamFormatterTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with a Jackson `JsonParser` over an `InputStream` view of `src` and a `JsonGenerator` with `DefaultPrettyPrinter`, configured for "`: `" separators and 2-space object and array indentation. Copy tokens one by one. Numbers go through `writeNumber(parser.text)`. Set `StreamReadConstraints` `maxNestingDepth = 1_000` and `maxNumberLength = 10_000`. Check `isActive()` every 4,096 tokens.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(payload): streaming JSON formatter with budget"`

---

### Task 5: Payload search

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/payload/PayloadSearch.kt`
- Test: `src/test/kotlin/app/mqttexplorer/payload/PayloadSearchTest.kt`

**Interfaces:**
- Produces: `object PayloadSearch { fun find(src: ByteSource, index: RowIndex, query: String, maxMatches: Int = 10_000, isActive: () -> Boolean): SearchResult? }`, `data class SearchResult(val matchRows: IntArray, val total: Int, val truncated: Boolean)`. Matching is on UTF-8 bytes, with ASCII letters compared case-insensitively and all other characters exactly.

- [ ] **Step 1: Write the failing tests:** case-insensitive ASCII; exact non-ASCII ("Ä" does not match "ä"); a match spanning a wrap boundary is found and reported on its first row; truncation at `maxMatches`; cancellation returns `null`; 25 MB is scanned in under 2 s.
- [ ] **Step 2:** Run `./gradlew test --tests '*PayloadSearchTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement a naive byte scan with a first-byte prefilter. Map the match offset to a row by binary search on `rowStarts`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(payload): cancellable byte-level search"`

---

### Task 6: Payload job coordinator

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/payload/{PayloadJobs,PayloadView}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/payload/PayloadJobsTest.kt`

**Interfaces:**
- Consumes: `SelectionSnapshot`, `RowIndex`, `JsonStreamFormatter`, `PayloadSearch`, `PayloadLedger` (via `StateOwner.withState` for `FORMATTED` holds).
- Produces: `class PayloadJobs(owner: StateOwner, limits: RuntimeLimits, dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2))` with `val view: StateFlow<PayloadView>`, `val search: StateFlow<SearchState>`, `fun show(record: MessageRecord?, mode: ViewMode, selectionRevision: Long)`, `fun find(query: String)`.
  - `enum class ViewMode { RAW, FORMATTED }`
  - `sealed interface PayloadView { val selectionRevision: Long }` with `None`, `Loading`, `Empty` ("Empty payload (0 bytes)."), `NotRetained`, and `Ready(selectionRevision, src: ByteSource, index: RowIndex, mode: ViewMode, json: Boolean, gutter: GutterMode, notice: Notice?)`.
  - `enum class GutterMode { LINE_NUMBERS, BYTE_OFFSETS }`. Use `BYTE_OFFSETS` when `lineCount == 1 && rowCount > 1`.
  - `data class Notice(val kind: NoticeKind, val text: String)`
  - `sealed interface SearchState { data object Idle; data object Running; data class Done(val result: SearchResult) }`
- Notice copy (verbatim from the mockup):
  - Formatted above budget: "Formatted view isn’t available: {size} is above the {budget} formatting budget. The raw view below is complete."
  - Formatted invalid: "Not valid JSON. Showing the payload as text."
  - Large raw: "{bytes} bytes · one line, wrapped into {rows} rows of 100 characters · rows are decoded as you scroll · gutter shows byte offset"

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `new selection cancels the running job and stale results are dropped`()   // Review Focus 2: 10 show() calls; only last selectionRevision reaches view; cancelled jobs counted
@Test fun `formatted mode falls back to raw with notice when invalid`()
@Test fun `formatted output is held as FORMATTED and released on next show`()
@Test fun `find runs on the current view and is cancelled by a new show`()
@Test fun `byte offset gutter for single long line`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*PayloadJobsTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with one `Job` slot for the view and one for search, both `cancelAndJoin`ed before starting a new job. Results are published only if `selectionRevision` still equals the latest requested revision.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(payload): cancellable payload jobs with stale-result protection"`

---

### Task 7: Inspect UI

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/ui/inspect/{InspectPane,MetadataGrid,HistoryColumn,PayloadViewer,JsonRowHighlighter,Clipboard}.kt`
- Create: `src/main/kotlin/app/mqttexplorer/ui/RightPane.kt` (Inspect/Publish tabs)
- Modify: `AppWindow.kt`, `AppGraph.kt`
- Test: `src/test/kotlin/app/mqttexplorer/ui/inspect/{JsonRowHighlighterTest,InspectPaneUiTest}.kt`

**Interfaces:**
- Consumes: `SelectionSnapshot`, `PayloadJobs`, `StateOwner.pin/followLatest`.
- Produces: `@Composable fun InspectPane(selection: SelectionSnapshot?, view: PayloadView, search: SearchState, version: MqttVersion, connected: Boolean, actions: InspectActions)`, `interface InspectActions { fun copyTopic(); fun copyToPublisher(r: MessageRecord); fun prepareRetainedClear(topic: String); fun pin(id: Long); fun followLatest(); fun setMode(m: ViewMode); fun find(q: String); fun copyAll() }`, `object JsonRowHighlighter { fun highlight(row: String, startsInString: Boolean): AnnotatedString }`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `highlighter colors keys strings numbers literals and honors string state`()
@Test fun `structural selection shows grouping text`()   // "<path> has no message of its own. It groups N topics with N messages. Expand it and pick a topic."
@Test fun `empty states`()   // no selection connected: "Select a topic in the tree to inspect its latest message."; disconnected: "Connect to an environment to start receiving messages."
@Test fun `pin banner copy`()   // "Pinned message from HH:MM:SS.mmm · 3 newer messages since" / "· no longer in history, kept while pinned", button "Back to latest"
@Test fun `mqtt 3 shows properties unavailable`()   // "Not available on an MQTT 3.1.1 connection"
@Test fun `user properties keep order and duplicates`()
```

- [ ] **Step 2:** Run `./gradlew test --tests 'app.mqttexplorer.ui.inspect.*'`. Expected: FAIL.
- [ ] **Step 3:** Implement per mockup:
  - **Header:** the selectable topic plus "Copy topic", "Copy to publisher" and "Clear retained message…".
  - **Metadata grid:** Received, Size ("N bytes"), QoS, Retain flag ("set (retained delivery)"/"not set"), Content type, Payload format, Message expiry ("N s (as received)"), Response topic, Correlation data, and "User properties (N, in received order)". Missing values show as faint "not set".
  - **History column:** 190 dp, `LazyColumn`, header "History · N kept · oldest HH:MM:SS.mmm", entries "time size · R", footer "Follow latest".
  - **Viewer toolbar:** Raw/Formatted, Find (placeholder "Find in payload", result "N matches"/"No matches"), size info, "Copy all".
  - **Payload viewer:** a `LazyColumn` over `index.rowCount` with an 18 dp row height, a 92 dp gutter (line number, "↪", or a byte offset with thousands separators) and `VerticalScrollbar`. Rows decode lazily through `rowText`.
  - **Copy all:** decodes and sets the clipboard on `Dispatchers.IO`, then shows the toast "Copied N bytes from the original payload."
- [ ] **Step 4:** Run the tests. Expected: PASS. Run `./gradlew run`, select the 25 MB fixture topic (publish one with a test helper), scroll to the end, toggle Formatted, and run Find.
- [ ] **Step 5:** Commit: `git commit -m "feat(ui): inspect pane with history and virtualized payload viewer"`

---

### Task 8: Publisher draft and validation

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/publisher/{PublisherDraft,DraftValidator}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/publisher/DraftValidatorTest.kt`

**Interfaces:**
- Produces:
  - `data class PublisherDraft(val revision: Long, val profileId: String, val topic: String, val payload: DraftPayload, val qos: Qos, val retain: Boolean, val properties: DraftProperties)`
  - `sealed interface DraftPayload { data class Text(val text: String, val format: TextFormat); data class Original(val payload: Payload, val reason: OriginalReason) }`, `enum class TextFormat { JSON, TEXT }`, `enum class OriginalReason { ABOVE_EDIT_LIMIT, NOT_UTF8 }`
  - `data class DraftProperties(val userProperties: List<UserProperty> = emptyList(), val contentType: String = "", val payloadFormat: PayloadFormatChoice = PayloadFormatChoice.OMITTED, val expiryEnabled: Boolean = false, val expiryText: String = "", val expiryCopiedFromReceived: Boolean = false, val responseTopic: String = "", val correlationText: String = "", val correlationEncoding: CorrelationEncoding = CorrelationEncoding.UTF8)`, `enum class PayloadFormatChoice { OMITTED, UNSPECIFIED, UTF_8 }`, `enum class CorrelationEncoding { UTF8, BASE64 }`
  - `enum class DraftField { TOPIC, PAYLOAD, QOS, RETAIN, SIZE, EXPIRY, RESPONSE_TOPIC, CORRELATION, CONTENT_TYPE, USER_PROPERTY }`
  - `object DraftValidator { fun validate(d: PublisherDraft, version: MqttVersion, caps: BrokerCapabilities?): Map<DraftField, String>; fun encodedPayloadBytes(d: PublisherDraft): Int; fun toRequest(d: PublisherDraft, version: MqttVersion): PublishRequest }` (`toRequest` only when `validate` is empty)

- [ ] **Step 1: Write the failing tests** (messages verbatim)

```kotlin
@Test fun `empty payload is 0 bytes and skips JSON check`() { assertEquals(0, DraftValidator.encodedPayloadBytes(draft(text = "", format = JSON))); assertTrue(DraftValidator.validate(draft(text = "", format = JSON), V5, null).isEmpty()) }
@Test fun `invalid JSON message`() { assertEquals("Payload isn’t valid JSON. Fix it, or switch the format to Text to send it as is.", v(draft(text = "{", format = JSON))[PAYLOAD]) }
@Test fun `expiry range`() { assertEquals("Enter whole seconds (0 to 4,294,967,295).", v(withExpiry("4294967296"))[EXPIRY]); assertTrue(v(withExpiry("0")).isEmpty()) }
@Test fun `response topic and base64`() { /* "A response topic can’t contain wildcards." / "Not valid Base64." */ }
@Test fun `broker capabilities`() { /* QoS 2 with maximumQos=1 → "This broker accepts QoS up to 1."; retain with retainAvailable=false → "This broker doesn’t support retained messages."; size over maximumPacketSize → "The message is N bytes; the broker accepts up to M." */ }
@Test fun `utf8 string limit`() { /* content type of 65,536 bytes → "Too long: 65,536 bytes, the limit is 65,535." */ }
@Test fun `request keeps omitted vs zero and property order`() { /* expiry disabled → null; "0" → 0; PFI OMITTED → null, UNSPECIFIED → UNSPECIFIED; user props order and dups kept; correlation base64 → exact bytes */ }
@Test fun `mqtt 3 request has no properties`()
@Test fun `original payload is sent byte-exact`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*DraftValidatorTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. Topic validation reuses `TopicNames.validateTopicName`. Packet size is estimated as payload + topic + properties + 64 bytes.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(publisher): draft model and validation"`

---

### Task 9: Draft factory — copy from incoming, retained clear

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/publisher/DraftFactory.kt`
- Test: `src/test/kotlin/app/mqttexplorer/publisher/DraftFactoryTest.kt`

**Interfaces:**
- Produces: `class DraftFactory(limits: RuntimeLimits) { fun blank(profileId: String): PublisherDraft; fun copyFrom(r: MessageRecord, profileId: String): PublisherDraft; fun retainedClear(topic: String, profileId: String): PublisherDraft }`

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `copy keeps topic qos props and turns retain off`()
@Test fun `copy keeps duplicate user properties in order`()
@Test fun `copy keeps correlation bytes exactly, as UTF-8 when valid else Base64`()
@Test fun `copy marks expiry as copied from received`()
@Test fun `payload above edit limit stays Original ABOVE_EDIT_LIMIT`()
@Test fun `invalid utf8 payload stays Original NOT_UTF8`()   // Review Focus 1
@Test fun `valid json payload becomes Text JSON, otherwise Text TEXT`()
@Test fun `retained clear is empty, retain on, QoS 1, no properties`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*DraftFactoryTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. The `DRAFT` ledger hold for `Original` payloads is taken by `PublisherController` (task 12) through `StateOwner.withState`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(publisher): copy-from-incoming and retained-clear drafts"`

---

### Task 10: Publish over HiveMQ and the publish service

**Files:**
- Modify: `mqtt/MqttConnection.kt` (add `suspend fun publish(request: PublishRequest): PublishOutcome`), `HiveMq5Connection.kt`, `HiveMq3Connection.kt`, `testing/FakeMqttConnection.kt`
- Create: `src/main/kotlin/app/mqttexplorer/mqtt/{PublishRequest,PublishOutcome}.kt`, `src/main/kotlin/app/mqttexplorer/publisher/{PublishService,PublishOperation}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/publisher/PublishServiceTest.kt`

**Interfaces:**
- Produces:
  - `data class PublishRequest(val topic: String, val payload: Payload, val qos: Qos, val retain: Boolean, val properties: PublishProperties?)`
  - `sealed interface PublishOutcome { data class Acknowledged(val text: String); data object Submitted; data class Refused(val reason: String); data object ConnectionLost }`. MQTT 5 reason text has the form "Not authorized (0x87)".
  - `class PublishService(connections: ConnectionManager, scope: CoroutineScope, maxOutstanding: Int = 8) { val operations: StateFlow<List<PublishOperation>>; fun send(draft: PublisherDraft, version: MqttVersion): SendResult }` keeps the last 20 operations. `sealed interface SendResult { data class Started(val op: PublishOperation); data class Blocked(val message: String) }`.
  - `data class PublishOperation(val id: Long, val profileId: String, val profileName: String, val generation: Generation, val topic: String, val bytes: Int, val qos: Qos, val retain: Boolean, val status: OperationStatus)`; `sealed interface OperationStatus { data object Sending; data class Done(val message: String); data class Failed(val message: String); data class Unknown(val message: String) }`
- Result copy (verbatim; `{ack}` = "handed to the connection (QoS 0 has no acknowledgment)" | "PUBACK Success (0x00)" | "PUBREC/PUBCOMP Success (0x00)"):
  - Sending: "Sending N bytes to {topic} on {env}…"
  - Done: "Published to {topic} on {env}: {ack}."
  - Empty retained done: "Empty retained message published to {topic} on {env}: {ack}. This clears the retained value on this exact topic."
  - Refused: "Refused by {env}: {reason}."
  - Unknown: "Outcome unknown: the connection to {env} closed while sending. The message was not resent to {current}."
  - Blocked (not connected): "Not connected to {env}."
  - Blocked (wrong environment): "Not sent: {env} is no longer the active environment."
  - Blocked (backpressure): "Wait for earlier messages to finish sending (8 in progress)."

- [ ] **Step 1: Write the failing tests** (fake connection): one test per result copy line above. Also: the draft is serialized off the caller thread; the generation changes after Send → `Unknown`, and the fake for the new generation receives nothing (Review Focus 5); MQTT 3 never receives properties.
- [ ] **Step 2:** Run `./gradlew test --tests '*PublishServiceTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. HiveMQ MQTT 5 uses `toAsync().publishWith()`, with `.payload(bytes)`, `.qos`, `.retain`, `.contentType`, `.payloadFormatIndicator`, `.messageExpiryInterval` or `.noMessageExpiry()`, `.responseTopic`, `.correlationData`, and `.userProperties(Mqtt5UserProperties.of(list))`. Map `Mqtt5PublishResult`/`Mqtt5PubAckException` reason codes. MQTT 3 uses the same call without properties.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(publisher): generation-bound publish service with honest outcomes"`

---

### Task 11: Broker round-trip integration tests

**Files:**
- Modify: `src/test/kotlin/app/mqttexplorer/testing/HiveMqTlsBroker.kt` (options `retainAvailable: Boolean = true`, `maxQos: Int = 2` written into `config.xml`)
- Test: `src/test/kotlin/app/mqttexplorer/publisher/PublishRoundTripIT.kt` (`@Tag("integration")`)

- [ ] **Step 1: Write the tests**

```kotlin
@Test fun `mqtt 5 properties round trip`()   // user props [a=1,a=2,b=3] order+dups, contentType, correlation [0x00,0xFF,0x10], responseTopic
@Test fun `expiry omitted vs zero`()         // retained publish with expiry omitted → fresh subscriber gets it; with expiry 0 → fresh subscriber gets none within 2 s
@Test fun `payload format indicator omitted vs unspecified`()  // D13: record what the subscriber sees for each
@Test fun `empty retained publish clears exact topic only`()   // t="a" retained, t/child="c" retained; publish 0 bytes retain on t → fresh sub t: none; fresh sub t/child: "c"
@Test fun `empty non-retained publish keeps retained value`()
@Test fun `25 MB JSON and text publish and receive byte-exact`()   // SHA-256 equal
@Test fun `mqtt 3_1_1 empty retained clear works`()
@Test fun `broker without retain or with max qos 1 is reported before dispatch`()  // capabilities from CONNACK → validator messages
```

- [ ] **Step 2:** Run `./gradlew integrationTest --tests '*PublishRoundTripIT*'`. Expected: all pass except possibly the PFI test.
- [ ] **Step 3:** If the PFI test shows that "omitted" and "unspecified (0)" arrive the same way, or that the client cannot send an explicit 0: stop, record the finding under D13 in the master log, and ask the user whether the editor keeps three choices or offers two. Otherwise mark D13 "Verified".
- [ ] **Step 4:** Commit: `git commit -m "test: broker round trips for properties, retained clear and 25 MB payloads"`

---

### Task 12: Publish UI

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/ui/publish/{PublishPane,PublisherController,PropertiesSection,ReadOnlyPayload}.kt`
- Modify: `RightPane.kt`, `AppGraph.kt` (copy-to-publisher switches tab; a workspace reset replaces the draft with `blank`)
- Test: `src/test/kotlin/app/mqttexplorer/ui/publish/{PublisherControllerTest,PublishPaneUiTest}.kt`

**Interfaces:**
- Consumes: tasks 8–10, `ConnectionManager.state`, `PayloadJobs`-style viewer (reuse `PayloadViewer` for read-only payloads).
- Produces: `class PublisherController(factory: DraftFactory, service: PublishService, owner: StateOwner, scope: CoroutineScope) { val draft: StateFlow<PublisherDraft>; val errors: StateFlow<Map<DraftField, String>>; val summary: StateFlow<String>; fun edit(transform: (PublisherDraft) -> PublisherDraft); fun copyFrom(r: MessageRecord); fun prepareRetainedClear(topic: String); fun send() }`. Validation and byte counting run on `Dispatchers.Default`, latest-wins.

- [ ] **Step 1:** Show the user the Review Focus 1 copy for non-UTF-8 payloads and agree on it.
- [ ] **Step 2: Write the failing tests**

```kotlin
@Test fun `summary line`()   // "412 bytes · UTF-8 · QoS 1 · retain → prod-eu"; Original: "25,000,000 bytes · original bytes, unmodified · QoS 1 → prod-eu"; disconnected adds " · not connected"
@Test fun `retain hint copy`()  // empty+retain: "Empty retained message: clears the retained value on this exact topic. Child topics and local history are not affected."; empty no retain: "Empty message without retain: an existing retained value on this topic is kept."; non-empty retain: "The broker keeps this as the retained value for this exact topic."
@Test fun `mqtt 3 replaces properties with explanation`()  // "MQTT 5 properties are unavailable on an MQTT 3.1.1 connection. Topic, payload, QoS and retain still work, including clearing a retained message."
@Test fun `above edit limit shows read-only viewer with banner`()  // "25.0 MB is above the 1.0 MB edit limit. The original bytes are sent unmodified."
@Test fun `copied expiry hint`()  // "Copied from a received message. The broker may already have reduced it; it is sent as a new interval."
@Test fun `send disabled while errors exist or disconnected`()
@Test fun `workspace reset discards the draft`()
```

- [ ] **Step 3:** Run `./gradlew test --tests 'app.mqttexplorer.ui.publish.*'`. Expected: FAIL.
- [ ] **Step 4:** Implement per mockup:
  - **Top:** the environment banner "Publishing to **env** host chip state".
  - **Fields:** Topic, then Payload with JSON/Text and "Empty payload", a monospace text area, or the read-only viewer.
  - **Below the payload:** QoS 0/1/2, Retain, and the retain hint.
  - **Properties:** a collapsible "MQTT 5 properties" section with user property rows, Content type, the Payload format indicator select ("Omitted" / "0 · unspecified bytes" / "1 · UTF-8"), Message expiry ("Set expiry", seconds, "seconds · not set means no expiry, 0 expires immediately"), Response topic, and Correlation data with UTF-8/Base64.
  - **Bottom:** a pinned bar with the summary and "Send", with the result line above it.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `git commit -m "feat(ui): publish pane with MQTT 5 properties and retained clear"`

---

### Task 13: Slice 3 exit gate (first usable release)

**Files:**
- Create: `docs/evidence/slice-3.md`

- [ ] **Step 1:** Run `./gradlew test integrationTest`. Expected: all pass. Record the summary.
- [ ] **Step 2:** Against a real environment, on Linux and Windows: inspect the latest message and the history, pin an entry while traffic flows, copy it to the publisher, edit it, send it, prepare a retained clear on a scratch topic and send it, and confirm that the child retained value remains (fresh subscription). Record screenshots.
- [ ] **Step 3:** Publish a 25 MB JSON payload and a 25 MB text payload from a helper while baseline traffic runs. Inspect raw and formatted views, run Find, copy to the publisher, and send unmodified. Record the UI responsiveness observations and the resident memory shown in the status strip.
- [ ] **Step 4:** Update the master status board (slice 3 → Done, "first usable release") and commit: `git commit -m "docs: slice 3 evidence and status"`
