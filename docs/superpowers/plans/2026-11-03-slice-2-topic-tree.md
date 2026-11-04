# Slice 2 — Topic State, Virtualized Tree, Periodic UI Updates — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Read the master plan first: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`.

**Goal:** Received messages flow through a bounded ingress queue into a single-threaded state owner. The state owner keeps the topic index and its counters. The tree, its counters and the status strip in the UI update every 250 ms without blocking.

**Architecture:** The HiveMQ callback calls `IngressQueue.offer`. The `StateOwner` coroutine runs on a dedicated single thread, drains the queue in batches and applies each record to `TopicIndex`. On the same thread, `UiBridge` ticks every `flushIntervalMs`. Each tick produces an immutable `UiRevision` holding the full list of visible rows: nodes cache their last `RowSummary`, so only dirty nodes allocate. Because each revision is a full snapshot, a `StateFlow` can conflate revisions without losing changes (spec §6 "regenerate visible state"). Compose renders the rows in a `LazyColumn`.

**Tech Stack:** Kotlin coroutines, Compose Desktop (`LazyColumn`, `VerticalScrollbar`), JNA platform (Windows memory, D11).

**Spec:** §5 (Topic tree), §6 (One-second update requirement, Capacity and overload), §14 (Agreed layout: tree rows, status strip), §15 (Proposed internal data model, Execution boundaries, Receive algorithm steps 1, 2, 4, 5, 6).

## Global Constraints

- The MQTT callback only stamps the time, takes ownership of the payload and enqueues (bounded). It never parses, formats, renders or waits for the UI (§6, §15).
- Exactly one thread mutates runtime state (§6).
- The flush is periodic and independent of arrivals, never a debounce. The default is 250 ms and the configurable maximum is 1,000 ms (§6).
- A row's preview comes only from its exact topic and never from a descendant (§5 exact-topic rule).
- Counters: Topics = distinct descendant exact topics with messages, excluding the row itself. Messages = deliveries on the exact topic plus all descendants. Last = latest local reception on the exact topic or any descendant (§5).
- Topic names are preserved exactly: never trim, lowercase, collapse slashes or normalize Unicode (§15).
- Ingress loss and history eviction are separate counters with separate labels (§6).
- Update work proportional to topic depth, not to tree size (§15 step 2).

## Review Focus

1. **Empty topic levels** (`/a`, `a//b`, `a/`) must appear as their own rows and stay distinct from each other. The empty segment is shown as faint "(empty level)". This copy is not in the mockup, so confirm it with the user in task 6. Tests are in tasks 2 and 6.
2. **A topic that has its own messages and children** (`fleet/truck-001` plus `fleet/truck-001/gps`): the row shows its own preview and aggregate counts, and Topics excludes itself. Test is in task 2.
3. **A flat namespace with 20,000 top-level topics arriving in one burst**: one revision must be built in under 50 ms, and the UI only composes rows in view. Test is in task 4.
4. **Wall-clock jumps** (NTP, manual clock change): ages and activity fading use `receivedNanos` (monotonic), so they never go negative or freeze. Test is in task 4.
5. **Payloads that are not valid UTF-8** (binary sensor frames): the preview decodes with replacement characters and never throws. Test is in task 5.

---

### Task 1: Ingress queue

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/IngressQueue.kt`
- Test: `src/test/kotlin/app/mqttexplorer/runtime/IngressQueueTest.kt`

**Interfaces:**
- Consumes: `MessageRecord`, `RuntimeLimits` (`ingressMaxCount`, `ingressMaxBytes`, `maxPayloadBytes`).
- Produces: `class IngressQueue(limits: RuntimeLimits)` with `fun offer(record: MessageRecord)` (thread-safe, never blocks), `fun drainTo(out: MutableList<MessageRecord>, max: Int): Int`, `suspend fun awaitNonEmpty()`, `val counters: IngressCounters` (`queuedCount`, `queuedBytes`, `droppedCount`, `droppedBytes`, `payloadsRejected`, all `Long`, read atomically via `snapshot()`), `fun clear()`. `fun estimatedBytes(r: MessageRecord): Long = r.payloadSize + 2L * r.topic.length + 128`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `drops oldest when count is exceeded and counts the loss`() {
    val q = IngressQueue(RuntimeLimits(ingressMaxCount = 3)); (1L..5L).forEach { q.offer(rec(id = it)) }
    val out = mutableListOf<MessageRecord>(); q.drainTo(out, 10)
    assertEquals(listOf(3L, 4L, 5L), out.map { it.receiveId }); assertEquals(2, q.counters.snapshot().droppedCount)
}
@Test fun `drops oldest when bytes are exceeded`()
@Test fun `payload above the maximum is kept as metadata only`() {
    val q = IngressQueue(RuntimeLimits(maxPayloadBytes = 10)); q.offer(rec(payload = ByteArray(11)))
    val r = mutableListOf<MessageRecord>().also { q.drainTo(it, 1) }.single()
    assertNull(r.payload); assertEquals(11, r.payloadSize); assertEquals(1, q.counters.snapshot().payloadsRejected)
}
@Test fun `awaitNonEmpty resumes after offer from another thread`()
@Test fun `concurrent offers from 4 threads lose nothing within limits`()   // 4 × 50_000 offers, limits large → drained count 200_000, dropped 0
```

- [ ] **Step 2:** Run `./gradlew test --tests '*IngressQueueTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with an `ArrayDeque` guarded by a `ReentrantLock`, a conflated `Channel<Unit>` as the wake-up signal, and `AtomicLong` counters.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): bounded drop-oldest ingress queue"`

---

### Task 2: Topic index and counters

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/{TopicIndex,TopicNode}.kt`
- Test: `src/test/kotlin/app/mqttexplorer/runtime/TopicIndexTest.kt`

**Interfaces:**
- Consumes: `TopicNames.levels`, `MessageRecord`, `RuntimeLimits.topologyMaxTopics`.
- Produces:
  - `class TopicIndex(limits: RuntimeLimits)` with `val root: TopicNode`, `fun apply(record: MessageRecord): ApplyResult`, `fun find(path: String): TopicNode?`, `fun clear()`, `val exactTopicCount: Int`, `val untrackedDeliveries: Long`, `val inventoryComplete: Boolean`, `fun drainDirty(): Set<TopicNode>`.
  - `class TopicNode` (state-owner only) with `segment: String`, `path: String`, `depth: Int`, `parent: TopicNode?`, `children: Map<String, TopicNode>`, `latest: MessageRecord?`, `messageCount: Long`, `descendantTopicCount: Int`, `lastActivityNanos: Long`, `cachedRow: RowSummary?`.
  - `enum class ApplyResult { NEW_TOPIC, UPDATED, UNTRACKED }`
- Topology policy for slice 2 (final policy decided in slice 4, O3): once `exactTopicCount == topologyMaxTopics`, records for unknown topics are counted in `untrackedDeliveries`, are not added, and set `inventoryComplete = false`. Known topics keep updating.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `exact topic rule and aggregates`() {
    idx.apply(rec("fleet/truck-001", "online")); idx.apply(rec("fleet/truck-001/gps", "{}")); idx.apply(rec("fleet/truck-001/gps", "{}"))
    val truck = idx.find("fleet/truck-001")!!; val fleet = idx.find("fleet")!!
    assertEquals("online", truck.latest!!.payload!!.decodeUtf8()); assertEquals(3, truck.messageCount); assertEquals(1, truck.descendantTopicCount)
    assertNull(fleet.latest); assertEquals(3, fleet.messageCount); assertEquals(2, fleet.descendantTopicCount)
}
@Test fun `empty levels are distinct nodes`() {
    listOf("/a", "a//b", "a/", "a").forEach { idx.apply(rec(it)) }
    assertNotNull(idx.find("/a")); assertNotNull(idx.find("a//b")); assertNotNull(idx.find("a/")); assertNotEquals(idx.find("a/"), idx.find("a"))
    assertEquals(4, idx.exactTopicCount)
}
@Test fun `last activity propagates to all ancestors`()
@Test fun `dirty set contains changed node and ancestors only`()
@Test fun `topology limit stops adding topics and marks inventory incomplete`()
@Test fun `clear resets counters and inventory`()
```

- [ ] **Step 2:** Run `./gradlew test --tests '*TopicIndexTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with a `HashMap` of children per node (sorting happens at snapshot time). A node becomes a counted exact topic the first time it receives a record, at which point `descendantTopicCount++` is applied to every ancestor. Add the `Payload.decodeUtf8()` test helper as an extension in test sources.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): topic index with exact-topic latest values and aggregates"`

---

### Task 3: State owner and receive pipeline

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/StateOwner.kt`
- Modify: `src/main/kotlin/app/mqttexplorer/AppGraph.kt` (register `ingress::offer` as a `ConnectionManager` message sink; reset on `workspaceResets`)
- Test: `src/test/kotlin/app/mqttexplorer/runtime/StateOwnerTest.kt`

**Interfaces:**
- Consumes: `IngressQueue`, `TopicIndex`, `ConnectionManager.workspaceResets`, `ConnectionManager.generation`.
- Produces: `class StateOwner(limits: RuntimeLimits, ingress: IngressQueue, context: CoroutineContext = newSingleThreadContext("state-owner"))` with `fun start(scope: CoroutineScope)`, `suspend fun <T> withState(block: StateAccess.() -> T): T` (runs on the owner thread; slices 3 and 5 use it for consistent snapshots), `fun setExpanded(path: String, expanded: Boolean)`, `fun collapseAll()`, `fun clearWorkspace()`, `fun resetFor(generation: Generation)`, `val processedCount: Long`. `interface StateAccess { val index: TopicIndex; val expanded: Set<String>; val generation: Generation }`. Slice 3 adds `history` and `ledger` to it.

- [ ] **Step 1: Write the failing tests** (pass a `StandardTestDispatcher` as `context`)

```kotlin
@Test fun `drains in batches of at most 2000 and yields between batches`()   // 5_000 queued → 3 batches; a withState call queued meanwhile runs before the 3rd batch
@Test fun `records from an old generation are ignored`()
@Test fun `resetFor clears index and ingress, keeps expansion`()
@Test fun `clearWorkspace keeps generation and expansion`()
@Test fun `callback thread never touches TopicIndex`()   // offer from a non-owner thread; assert index mutated only on the owner thread (record Thread name in a test hook)
```

- [ ] **Step 2:** Run `./gradlew test --tests '*StateOwnerTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement the loop: `while (isActive) { ingress.awaitNonEmpty(); repeat { drainTo(buf, 2000); buf.forEach(index::apply); buf.clear(); yield() } until empty }`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): single-thread state owner with batched draining"`

---

### Task 4: UI bridge and revisions

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/{UiBridge,UiRevision,RowSummary,StatusCounters}.kt`
- Create: `src/main/kotlin/app/mqttexplorer/diag/LatencyRecorder.kt`
- Test: `src/test/kotlin/app/mqttexplorer/runtime/UiBridgeTest.kt`

**Interfaces:**
- Consumes: `StateOwner`, `TopicIndex.drainDirty`, `IngressQueue.counters`, `PreviewText.of` (task 5).
- Produces:
  - `class UiBridge(owner: StateOwner, limits: RuntimeLimits, latency: LatencyRecorder, clock: () -> Long = System::nanoTime)` with `val revisions: StateFlow<UiRevision>`, `fun start(scope: CoroutineScope)`, `fun reportDisplayed(revision: Long, displayedNanos: Long)`.
  - `data class UiRevision(val generation: Generation, val revision: Long, val rows: List<RowSummary>, val totalTopics: Int, val totalMessages: Long, val inventoryComplete: Boolean, val status: StatusCounters, val oldestIncludedReceiveNanos: Long?, val handoffNanos: Long)`
  - `data class RowSummary(val path: String, val segment: String, val depth: Int, val hasChildren: Boolean, val expanded: Boolean, val descendantTopics: Int, val messages: Long, val lastActivityNanos: Long, val preview: PreviewText)`
  - `data class StatusCounters(val receivedPerSecond: Double, val processed: Long, val queuedCount: Long, val queuedBytes: Long, val ingressLoss: Long, val payloadsRejected: Long, val untrackedDeliveries: Long, val historyCount: Long = 0, val historyBytes: Long = 0, val oldestHistoryAt: Instant? = null, val evicted: Long = 0, val residentBytes: Long? = null, val displayLagMs: Long)`. Slice 3 fills the history fields.
  - `class LatencyRecorder { fun record(stage: LatencyStage, nanos: Long); fun snapshot(): Map<LatencyStage, LatencySummary> }`, `enum class LatencyStage { CALLBACK_TO_PROCESSED, PROCESSED_TO_HANDOFF, HANDOFF_TO_DISPLAY }`, `data class LatencySummary(val count: Long, val p50Ms: Double, val p95Ms: Double, val maxMs: Double)` (HdrHistogram-free: a fixed-bucket histogram from 0 to 10 s in 1 ms buckets).

- [ ] **Step 1: Write the failing tests** (virtual time)

```kotlin
@Test fun `ticks every flush interval under continuous traffic`()   // feed 1 record every 10 ms for 2 s → 8 revisions at 250 ms spacing (no debounce)
@Test fun `flush interval above 1000 ms is rejected`() { assertFailsWith<IllegalArgumentException> { RuntimeLimits(flushIntervalMs = 1001) } }
@Test fun `unchanged rows are the same instance across revisions`()  // assertSame on an untouched sibling row
@Test fun `collapsed descendants produce no rows but update ancestor counts`()
@Test fun `revision from previous generation is never emitted after reset`()
@Test fun `20_000 visible rows build in under 50 ms`()                // Review Focus 3, real clock, warm-up 3 runs
@Test fun `ages use monotonic nanos`()                               // Review Focus 4: rows carry lastActivityNanos only; no Instant used for age
```

- [ ] **Step 2:** Run `./gradlew test --tests '*UiBridgeTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement. On each tick, inside `owner.withState`, rebuild `RowSummary` objects for dirty nodes, walk the expanded nodes (children sorted with `compareBy(String.CASE_INSENSITIVE_ORDER)` then natural-number aware: segments containing digits compare numerically by digit runs), and emit the revision. Record `CALLBACK_TO_PROCESSED` in `StateOwner` (task 3 hook) and `PROCESSED_TO_HANDOFF` here. The received rate is an exponentially smoothed count per tick: `rate = 0.6*rate + 0.4*(delta*1000/flushIntervalMs)`.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): periodic UI bridge with full-snapshot revisions"`

---

### Task 5: Bounded preview text

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/runtime/PreviewText.kt`
- Test: `src/test/kotlin/app/mqttexplorer/runtime/PreviewTextTest.kt`

**Interfaces:**
- Produces: `sealed interface PreviewText { data object None; data object Empty; data class Text(val text: String); data class Large(val sizeLabel: String, val text: String); data object NotRetained; companion object { fun of(record: MessageRecord?, limits: RuntimeLimits): PreviewText; fun sizeLabel(bytes: Long): String } }`. `Large` is used when `payloadSize > limits.editLimitBytes`. `sizeLabel` uses decimal units like the mockup: `412 B`, `1.2 kB`, `25.0 MB`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun `structural node has no preview`() { assertEquals(PreviewText.None, PreviewText.of(null, limits)) }
@Test fun `empty payload`() { assertEquals(PreviewText.Empty, PreviewText.of(rec(payload = ByteArray(0)), limits)) }
@Test fun `decodes only the first 2048 bytes and cuts at 140 chars without splitting a code point`()
@Test fun `newlines and tabs become spaces`()
@Test fun `invalid utf8 uses replacement characters`()   // Review Focus 5: bytes [0xC3, 0x28, 0xFF] → "�(�"
@Test fun `large payload shows size label`() { assertEquals("25.0 MB", (PreviewText.of(rec(size = 25_000_000), limits) as PreviewText.Large).sizeLabel) }
@Test fun `rejected payload`() { assertEquals(PreviewText.NotRetained, PreviewText.of(rec(payload = null, size = 30_000_000), limits)) }
```

- [ ] **Step 2:** Run `./gradlew test --tests '*PreviewTextTest*'`. Expected: FAIL.
- [ ] **Step 3:** Implement with a `CharsetDecoder` set to `CodingErrorAction.REPLACE` over `copyRange(0, min(size, 2048))`. Previews are computed only when a node's `RowSummary` is rebuilt in a tick (task 4), not per message.
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(runtime): bounded exact-topic preview text"`

---

### Task 6: Topic tree UI

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/ui/tree/{TreePane,TreeRow,AgeFormat,TreeKeyboard}.kt`
- Modify: `src/main/kotlin/app/mqttexplorer/ui/AppWindow.kt` (left slot), `AppGraph.kt`
- Test: `src/test/kotlin/app/mqttexplorer/ui/tree/{AgeFormatTest,TreePaneUiTest}.kt`

**Interfaces:**
- Consumes: `UiBridge.revisions`, `StateOwner.setExpanded/collapseAll/clearWorkspace`.
- Produces: `@Composable fun TreePane(revision: UiRevision, selectedPath: String?, nowNanos: Long, onToggle: (String, Boolean) -> Unit, onSelect: (String) -> Unit, onCollapseAll: () -> Unit, onClear: () -> Unit)`, and `class SelectionState { var selectedPath: String? }`, which slice 3 consumes. `object AgeFormat { fun format(ageNanos: Long): String; fun activityAlpha(ageNanos: Long): Float }`.

- [ ] **Step 1:** Show the user the "(empty level)" label for empty segments (Review Focus 1) and get agreement. Change the copy if they want something else.
- [ ] **Step 2: Write the failing tests**

```kotlin
@Test fun `age format matches mockup`() {
    assertEquals("0.3s", AgeFormat.format(300.ms)); assertEquals("12s", AgeFormat.format(12.s)); assertEquals("4m", AgeFormat.format(4.min)); assertEquals("2h", AgeFormat.format(2.h))
    assertEquals(1f, AgeFormat.activityAlpha(0)); assertEquals(0f, AgeFormat.activityAlpha(2_500.ms))
}
@Test fun `twisty toggles expansion without selecting, row click selects without expanding`()
@Test fun `arrow keys move, right expands, left collapses or goes to parent`()
@Test fun `structural row shows no preview and zero topics shows en dash`()   // "–"
@Test fun `header and footer copy`()   // "Topic", "Topics", "Messages", "Last", "Payload on this exact topic"; footer "Counts are received deliveries since the workspace started. Structural rows show no payload."
```

- [ ] **Step 3:** Run `./gradlew test --tests 'app.mqttexplorer.ui.tree.*'`. Expected: FAIL.
- [ ] **Step 4:** Implement per mockup. Use a `LazyColumn` keyed by `path`, a 22 dp row height and the grid columns `minmax(170dp,1.1fr) | 58dp | 76dp | 58dp | 1.5fr`. Numbers are right-aligned in mono with tabular figures and thousands separators. The Last column shows a 6 dp amber dot with `activityAlpha`. The preview is mono, muted and ellipsized; a `Large` preview shows the faint size label first. Add `VerticalScrollbar`, a pane header ("Topics" + "N topics · N messages"), "Collapse all", "Clear workspace" (toast "Workspace cleared. Counters and history start from zero.") and a banner "Topic limit reached: N deliveries to new topics are not shown." when `!inventoryComplete`. After applying a revision, call `bridge.reportDisplayed(revision, withFrameNanos { it })` from a `LaunchedEffect(revision.revision)`.
- [ ] **Step 5:** Run the tests. Expected: PASS.
- [ ] **Step 6:** Commit: `git commit -m "feat(ui): virtualized topic tree with aligned counters"`

---

### Task 7: Status strip and process memory

**Files:**
- Create: `src/main/kotlin/app/mqttexplorer/diag/ProcessMemory.kt`
- Create: `src/main/kotlin/app/mqttexplorer/ui/status/StatusStrip.kt`
- Modify: `UiBridge.kt` (sample `ProcessMemory` once per second), `AppWindow.kt`, `build.gradle.kts` (`jna-platform`)
- Test: `src/test/kotlin/app/mqttexplorer/diag/ProcessMemoryTest.kt`, `src/test/kotlin/app/mqttexplorer/ui/status/StatusStripUiTest.kt`

**Interfaces:**
- Produces: `object ProcessMemory { fun residentBytes(): Long? }` (Linux `/proc/self/status` `VmRSS`; Windows JNA `Psapi.GetProcessMemoryInfo(...).WorkingSetSize`; other OSes `null`), `@Composable fun StatusStrip(status: StatusCounters, flushIntervalMs: Long, flushed: Boolean)`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test @EnabledOnOs(OS.LINUX, OS.WINDOWS) fun `resident bytes is plausible`() { val r = ProcessMemory.residentBytes()!!; assertTrue(r in 20_000_000L..8_000_000_000L) }
@Test fun `status copy matches mockup`() {
    // "500 msg/s", "Processed 1,661", "Ingress queue 0 · 0 B", "History 0 msgs · 0 B", "Evicted 0", "Ingress loss 0", "Memory 662.6 MB of 4.00 GB", "Display lag 180 ms", "Update every 250 ms"
}
@Test fun `ingress loss and rejected payloads use warning color only when non-zero`()
```

- [ ] **Step 2:** Run the tests. Expected: FAIL.
- [ ] **Step 3:** Implement. The 4 GB denominator is the fixed ceiling `4_000_000_000` shown as "4.00 GB". `residentBytes == null` shows "Memory n/a".
- [ ] **Step 4:** Run the tests. Expected: PASS.
- [ ] **Step 5:** Commit: `git commit -m "feat(ui): status strip with rates, loss and resident memory"`

---

### Task 8: Slice 2 exit gate

**Files:**
- Create: `docs/evidence/slice-2.md`

- [ ] **Step 1:** Run `./gradlew test integrationTest`. Expected: all pass.
- [ ] **Step 2:** Add an integration test `TreeIT` (`@Tag("integration")`) that uses `HiveMqTlsBroker`. A helper publisher sends 250 topics at 500 msg/s for 20 s. Assert that `UiBridge.revisions` emits at least every 300 ms, that `CALLBACK_TO_PROCESSED` + `PROCESSED_TO_HANDOFF` p95 < 1,000 ms, and that the final aggregate counts equal the published counts. Run it. Expected: PASS.
- [ ] **Step 3:** Run the app against a real environment. Expand and collapse deep branches during traffic, and record a screen capture showing the 250 ms updates and correct collapsed counts.
- [ ] **Step 4:** Update the master status board and commit: `git commit -m "docs: slice 2 evidence and status"`
