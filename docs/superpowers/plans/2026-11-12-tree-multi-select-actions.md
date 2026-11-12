# Tree Multi-Select Actions Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Multi-select in the topic tree with a context menu offering **Clear retained…** (confirmed zero-byte retained batch, cascading to descendants, with Stop and Retry the rest) and **Copy latest message** (`## topic` / payload text).

**Architecture:** A pure scope function walks the topic index on the state-owner thread and returns a frozen, tree-ordered list of exact topics with their latest records. A new `RetainedClearService` in `publisher/` sends one zero-byte retained publish per topic through its own window of 8, bound to a captured environment, `Generation` and `MqttConnection` instance, and exposes its progress and result as a `StateFlow`. The UI side holds the multi-selection (`TreeSelection`), shows a Material 3 dropdown menu at the pointer, the confirmation dialog, and a new interactive batch segment in the status strip.

**Tech Stack:** Kotlin, Compose Desktop (Material 3), kotlinx.coroutines, HiveMQ MQTT Client, JUnit 5, Testcontainers (HiveMQ CE).

**Spec:** `docs/superpowers/specs/2026-11-12-tree-multi-select-actions-design.md` (approved 2026-11-12). Read it before any task.

## Global Constraints

- Order of work (AGENTS.md): mockup → user agreement → spec + decision log → code. Tasks 3 onward must not start before the user agrees to the mockup (Task 1).
- Every clear publish: zero-byte payload, retain on, QoS 1, no MQTT 5 properties. Build it with `DraftValidator.toRequest(DraftFactory.retainedClear(topic, profileId), version)`, so it matches the single-topic draft exactly.
- Batch window: 8 outstanding publishes, separate from `PublishService.outstanding`. Only one batch at a time. Never write into `PublishService.operations`.
- A batch publish is sent only while `connections.activeConnection === capturedConnection` and the active profile is the captured one. Otherwise the topic counts as "not sent". Nothing is rerouted or resent.
- Outcomes: `PublishOutcome.Acknowledged`/`Submitted` → sent; `Refused` → refused (the reason is kept); `ConnectionLost` → outcome unknown. (`HiveMq5Connection` already maps reason codes ≥ 0x80 to `Refused`.)
- Result wording describes the publish, not broker state: "Sent empty retained messages to N topics on <env>". Never "Cleared".
- Copy: payloads at any size; not retained → `<payload not retained (memory limit)>`; invalid UTF-8 → `<binary payload, N bytes, not copied>`; zero bytes → empty line; total cap 64 MB (67,108,864 UTF-8 bytes).
- Dialog lists the first 10 topics. Cancel is the default and the Escape action.
- Logging: JBoss Logging only; topics, counts, QoS and outcomes, never payloads (`LoggingTest`).
- Owner-thread rule: the index is read only inside `StateOwner.withState { … }`.
- `./gradlew check` must pass before every commit; no detekt baseline growth. One commit per task, conventional prefixes.

## Review Focus

1. **Environment switch while the dialog is open:** the confirm button must become disabled, and nothing may be sent to the new environment. Test in Task 7.
2. **Reconnect mid-batch with the same `Generation`:** the remaining topics become "not sent", and none go out on the new connection. Test in Task 5.
3. **Selected parent and its selected child:** the child must appear once and in tree order, and the "below" count must not include explicitly selected topics. Test in Task 3.
4. **A right-click on an unselected row while others are selected:** the selection becomes that row only, and the menu acts on it alone. Test in Task 6.
5. **Copy of one 25 MB payload plus small ones:** the large payload is copied whole, and the cap stops at the entry that would cross 64 MB with an honest "Copied N of M". Test in Task 4.

---

### Task 1: Mockup — multi-select, context menu, dialog, batch status line

**Files:**
- Modify: `mockup/layout-mockup.html`

- [ ] **Step 1: Add multi-select to the mockup tree.** Ctrl-click toggles `.row.sel`; Shift-click selects the visible range from the anchor; Escape reduces the selection to the anchor. Inspect keeps showing the anchor.
- [ ] **Step 2: Add a right-click menu** at the pointer with **Clear retained…** and **Copy latest message**. If the clicked row is unselected, it becomes the only selection first. **Clear retained…** is shown disabled when the mockup's connection state is not Connected.
- [ ] **Step 3: Add the modal dialog**, worded verbatim from the spec (title, "Send an empty retained message to **N topics** on **<env>**.", an amber "Includes M topics below the selected nodes.", the first 10 topics + "… and K more", the note about topics not received, a destructive **Clear retained** button and a default **Cancel** button). Add a state toggle that shows the disabled button with "The connection changed. Close and select again."
- [ ] **Step 4: Add the status-strip batch segment** as its own element before the counters. Running: "Clearing retained: 120 of 400…" with **Stop**. Finished: "Sent empty retained messages to 398 topics on prod-eu; 2 refused (Not authorized)" with **Retry the rest** and **×**. Add a copy notice example: "Copied latest messages of 3 topics."
- [ ] **Step 5: Check it in a browser** (open the file directly), then commit.

```bash
git add mockup/layout-mockup.html
git commit -m "docs(mockup): tree multi-select, context menu, retained-clear dialog and batch status"
```

- [ ] **Step 6: GATE — ask the user to review the mockup.** Do not continue until they agree. Their changes go into the mockup first.

### Task 2: Spec and decision log

**Files:**
- Modify: `mqtt-discover-design-spec.md` (§5 Topic tree; §5 "Empty payloads and retained-message clearing"; §12 UC-06 and a new UC-09; §13 FR-10 and a new FR-13; §14 Agreed layout)
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` (decision log D28; backlog entry pointing to this plan)

- [ ] **Step 1: Edit the spec.** §5 Topic tree: multi-select and the context menu. §5 retained clearing: replace "Recursive/bulk retained clearing is outside the initial scope." with the bulk clear and its limits (only topics known locally, frozen scope, one confirmation, the binding to environment, generation and connection, Retry the rest). Note that "No extra modal confirmation" applies only to the single-topic draft. UC-09 "Bulk clear retained / copy latest; topics selected in tree". FR-13 "Multi-select tree actions: bulk retained clear and copy latest (D28)". §14: a bullet "Tree multi-select (D28, 2026-11-12)" that summarizes the mockup.
- [ ] **Step 2: Add D28** to the decision log: "Tree multi-select with context menu **Clear retained…** / **Copy latest message**; cascade to locally known descendant topics; frozen scope + environment/generation/connection captured together; one confirmation; own window of 8; Stop; Retry the rest; result wording describes the publish; copy format `## topic` + payload, placeholders, 64 MB cap. Design: `docs/superpowers/specs/2026-11-12-tree-multi-select-actions-design.md`, plan: `2026-11-12-tree-multi-select-actions.md`", status "Decided 2026-11-12 (user)".
- [ ] **Step 3: Commit**

```bash
git add mqtt-discover-design-spec.md docs/superpowers/plans/2026-11-03-mqtt-discover-master.md
git commit -m "docs: spec and D28 for tree multi-select clear retained and copy latest"
```

### Task 3: Action scope

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/runtime/TopicScope.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt` (only if `SEGMENT_ORDER` is not reachable from `runtime`; it is in `UiBridge.companion`, so reuse it)
- Test: `src/test/kotlin/app/mqttdiscover/runtime/TopicScopeTest.kt`

**Interfaces:**
- Produces:
  - `data class ScopeEntry(val topic: String, val latest: MessageRecord)`
  - `data class TopicScope(val entries: List<ScopeEntry>, val belowSelected: Int)` with `val topics: List<String>`
  - `fun TopicScope.Companion.collect(index: TopicIndex, selected: Collection<String>): TopicScope`. Owner thread only; call it inside `stateOwner.withState { TopicScope.collect(index, sel) }`.

- [ ] **Step 1: Write failing tests** in `TopicScopeTest`, building the index with `TopicIndex.apply` and the helpers in `runtime/Records.kt`:
  - `exact topic with children cascades`: topics `a`, `a/b`, `a/b/c`, `x`; selecting `["a"]` gives topics `["a","a/b","a/b/c"]` and `belowSelected == 2`.
  - `structural node contributes only descendants`: topics `s/1`, `s/2` (no `s`); selecting `["s"]` gives `["s/1","s/2"]` and `belowSelected == 2`.
  - `parent and child both selected are deduplicated`: selecting `["a/b/c","a"]` gives `["a","a/b","a/b/c"]` and `belowSelected == 1` (only `a/b` is below a selection without being selected itself).
  - `order follows the tree`: topics `n/10`, `n/9`, `n/a` come out in the order `UiBridge.SEGMENT_ORDER` gives.
  - `unknown path is ignored`: selecting `["gone"]` gives an empty scope.
  - `entries carry the latest record`: `entries.single { it.topic == "x" }.latest` is the record applied last on `x`.
- [ ] **Step 2: Run** `./gradlew test --tests '*TopicScopeTest*'`. Expected: FAIL (unresolved `TopicScope`).
- [ ] **Step 3: Implement `TopicScope.collect`.** Resolve each selected path with `index.find`. Drop any path that has a selected ancestor. Walk the remaining roots depth-first with `node.sortedCache ?: children.sortedWith(SEGMENT_ORDER)`, taking nodes with `latest != null`. Emit the roots in tree order (sort them by walking from `index.root` with the same comparator, or by comparing their level lists with `compareSegments`). `belowSelected` = entries whose topic is not in `selected`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Measure** a 100,000-topic scope (10 × 100 × 100) in the same test class, tagged like the other timing tests using `testing/PerfBudget`. Budget: under 200 ms. Record the measured time in the commit message.
- [ ] **Step 6: Commit** `feat(runtime): topic scope for tree multi-select actions`.

### Task 4: Copy latest text

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/tree/LatestCopy.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/LatestCopyTest.kt`

**Interfaces:**
- Consumes: `ScopeEntry` (Task 3).
- Produces: `data class LatestCopyResult(val text: String, val copied: Int, val total: Int)`, `object LatestCopy { const val CAP_BYTES = 67_108_864; fun format(entries: List<ScopeEntry>, capBytes: Int = CAP_BYTES): LatestCopyResult; fun notice(r: LatestCopyResult): String }`.

- [ ] **Step 1: Write failing tests**:
  - `two topics`: entries `a/b`=`{"v":1}`, `c`=`hi` → text `"## a/b\n{\"v\":1}\n## c\nhi\n"`, `copied == 2`.
  - `empty payload is an empty line`: `"## t\n\n"`.
  - `not retained`: `payload = null`, `payloadSize = 10` → `"## t\n<payload not retained (memory limit)>\n"`.
  - `binary`: bytes `0xff 0xfe 0x00` → `"## t\n<binary payload, 3 bytes, not copied>\n"`.
  - `large payload copied whole`: a 25 MB ASCII payload plus a small one → both copied, `copied == 2`.
  - `cap stops before the crossing entry`: `capBytes = 30`, three entries of about 12 bytes each → `copied == 2`, `total == 3`, and the text holds only the first two.
  - `notice`: `LatestCopyResult(_, 3, 3)` → `"Copied latest messages of 3 topics."`; `(_, 2, 3)` → `"Copied 2 of 3 topics; the clipboard limit is 64 MB."`.
- [ ] **Step 2: Run** `./gradlew test --tests '*LatestCopyTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** with `strictUtf8(payload.copyBytes())` from `core/Utf8.kt` for decoding. Count UTF-8 bytes of each formatted entry (header + payload text + newlines) against `capBytes`. Use `PreviewText.sizeLabel` only if a size label is needed elsewhere; the binary placeholder uses the exact grouped byte count (`Int.grouped()`).
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(tree): copy latest messages text format`.

### Task 5: Retained-clear batch service

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/publisher/RetainedClearService.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/AppGraph.kt` (construct it next to `publishService`)
- Test: `src/test/kotlin/app/mqttdiscover/publisher/RetainedClearServiceTest.kt` (rig like `PublishServiceTest`: `FakeBroker`, `ConnectionManager` with `StandardTestDispatcher`)

**Interfaces:**
- Consumes: `ConnectionManager.state`, `.activeConnection`, `DraftFactory.retainedClear`, `DraftValidator.toRequest`.
- Produces:
  - `data class ClearTarget(val profileId: String, val profileName: String, val generation: Generation, val connection: MqttConnection)`
  - `sealed interface ClearBatch { val target: ClearTarget; val total: Int`
    `data class Running(override val target: ClearTarget, override val total: Int, val done: Int) : ClearBatch`
    `data class Finished(override val target: ClearTarget, override val total: Int, val sent: Int, val refused: List<Pair<String, String>>, val unknown: List<String>, val notSent: List<String>, val stopped: Boolean) : ClearBatch { val leftovers: List<String> }` }
  - `fun ClearBatch.text(): String`
  - `class RetainedClearService(connections: ConnectionManager, scope: CoroutineScope, factory: DraftFactory, profileName: (String) -> String?, window: Int = 8, dispatcher: CoroutineDispatcher = Dispatchers.Default)` with:
    - `val batch: StateFlow<ClearBatch?>`
    - `fun captureTarget(): ClearTarget?`: non-null only when the state is `Connected` and `activeConnection` is non-null (connection read before state, as in `PublishService.send`)
    - `fun isCurrent(t: ClearTarget): Boolean`: `activeConnection === t.connection` and the active profile is `t.profileId`
    - `fun start(target: ClearTarget, topics: List<String>): Boolean`: false if a batch is `Running` or `!isCurrent(target)`
    - `fun stop()`, `fun dismiss()`

- [ ] **Step 1: Write failing tests**:
  - `sends one zero-byte retained QoS 1 publish per topic`: 3 topics → `broker.last.published` has 3 requests with `payload.size == 0`, `retain`, `Qos.AT_LEAST_ONCE`, and `properties` equal to what `DraftValidator.toRequest(factory.retainedClear(..), V5)` yields; final `Finished(sent = 3)`.
  - `never more than 8 outstanding`: `publishGate` held, 20 topics → `published.size == 8` until the gate is released; then 20.
  - `refused topics keep their reason`: the responder refuses `b` with `"Not authorized (0x87)"` → `refused == [("b","Not authorized (0x87)")]`, and `text()` == `"Sent empty retained messages to 2 topics on prod-eu; 1 refused (Not authorized (0x87))"`.
  - `reconnect mid-batch stops sending on the new connection` (Review Focus 2): gate held, 20 topics, `loseConnection()`, and the manager reconnects (same `Generation`, new `FakeMqttConnection`) → the new connection's `published` is empty, the in-flight ones are `unknown`, the rest `notSent`, and `sent + refused + unknown + notSent == total`.
  - `stop marks the rest not sent`: gate held, `stop()` → `Finished(stopped = true)`, and the text contains `"stopped"`.
  - `only one batch at a time`: a second `start` while `Running` returns false.
  - `captureTarget is null when not connected`.
  - `leftovers`: refused + unknown + notSent, in the original order.
  - `running text`: `Running(done = 120, total = 400).text()` == `"Clearing retained: 120 of 400…"`.
- [ ] **Step 2: Run** `./gradlew test --tests '*RetainedClearServiceTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.** One coroutine per batch on `dispatcher` with a `Semaphore(window)`. Before each publish, check `isCurrent(target)` and that the batch was not stopped; otherwise the topic goes to `notSent`. Update `Running.done` at most once per completion (a StateFlow; UI sampling is fine). Log one INFO summary per batch and one WARN per refused topic (topic + reason), using `org.jboss.logging.Logger`.
  - Finished text: `"Sent empty retained messages to {sent} topics on {env}"` + `"; {n} refused ({first reason})"` if any + `"; {n} outcome unknown"` + `"; {n} not sent"` + `" (stopped)"` when stopped, with `grouped()` numbers and singular "topic" for 1.
- [ ] **Step 4: Run** the tests. Expected: PASS. Also run `./gradlew test --tests '*LoggingTest*'`.
- [ ] **Step 5: Wire** `val retainedClear = RetainedClearService(connections, appScope, DraftFactory(limits), { profileNames[it] })` into `AppGraph`.
- [ ] **Step 6: Commit** `feat(publisher): retained-clear batch with own window, stop and connection binding`.

### Task 6: Tree multi-select and context menu

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/tree/TreeSelection.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt`, `src/main/kotlin/app/mqttdiscover/ui/tree/TreeRow.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/TreeSelectionTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/tree/TreePaneUiTest.kt`

**Interfaces:**
- Produces:
  - `class TreeSelection` (Compose state): `val anchor: String?`, `val selected: Set<String>`, `fun click(path: String, ctrl: Boolean, shift: Boolean, visible: List<String>)`, `fun rightClick(path: String)`, `fun reduceToAnchor()`, `fun clear()`. This replaces `SelectionState`; `anchor` is what Inspect shows.
  - New `TreePane` parameters: `selection: TreeSelection`, `canClear: Boolean`, `onClearRetained: () -> Unit`, `onCopyLatest: () -> Unit` (replacing `selectedPath`/`onSelect`; `TreePane` calls `onAnchorChange(path)` so App can call `stateOwner.select`).

- [ ] **Step 1: Write failing `TreeSelectionTest` tests**: plain click → `{p}`, anchor p; ctrl toggles in and out, and the anchor moves to the clicked row even when it is deselected; shift over `visible` selects the inclusive range from the anchor and keeps the anchor; right-click on an unselected row → `{p}` (Review Focus 4); right-click on a selected row keeps the set; `reduceToAnchor` → `{anchor}`; `clear` → empty, anchor null.
- [ ] **Step 2: Run** them. Expected: FAIL. Implement `TreeSelection`. Run them. Expected: PASS.
- [ ] **Step 3: Write failing UI tests** in `TreePaneUiTest`: Ctrl-click on two rows highlights both (`row:` test tags with a selected semantics flag; add `Modifier.semantics { selected = … }` to `TreeRow`); a right-click (`performMouseInput { rightClick() }`) shows the menu items `menu:clear` and `menu:copy`; `menu:clear` is disabled when `canClear = false`; clicking it calls `onClearRetained`; Escape reduces to the anchor.
- [ ] **Step 4: Implement.** Read modifiers from the pointer event (`PointerEvent.keyboardModifiers`) in `TreeRow`, and detect a secondary press with `onPointerEvent(PointerEventType.Press)` and `buttons.isSecondaryPressed`. The menu is a Material 3 `DropdownMenu` anchored at the pointer offset. Keyboard navigation (`TreeKeyboard`) moves the anchor and resets the selection to it. Run the UI tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(tree): multi-select and context menu`.

### Task 7: Dialog, status segment and App wiring

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/tree/ClearRetainedDialog.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt`, `src/main/kotlin/app/mqttdiscover/ui/status/StatusStrip.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/ClearRetainedDialogUiTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/status/StatusStripUiTest.kt`

**Interfaces:**
- Consumes: Tasks 3–6.
- Produces:
  - `@Composable fun ClearRetainedDialog(topics: List<String>, belowSelected: Int, envName: String, current: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit)`
  - A `StatusStrip` parameter `batch: ClearBatch?` with callbacks `onStop`, `onRetry`, `onDismiss`, rendered as its own segment before the counters.

- [ ] **Step 1: Write failing dialog UI tests** using the spec's copy verbatim: the count and environment line; the amber "Includes 2 topics below the selected nodes." only when `belowSelected > 0`; 12 topics → 10 listed + "… and 2 more"; `current = false` → the confirm button is disabled and "The connection changed. Close and select again." is shown (Review Focus 1); Escape calls `onCancel`.
- [ ] **Step 2: Write failing status strip tests**: `Running` shows the text and a `Stop` button; `Finished` with leftovers shows `Retry the rest` and `×`; `Finished` without leftovers shows only `×`.
- [ ] **Step 3: Run** them. Expected: FAIL. Implement both composables. Run them. Expected: PASS.
- [ ] **Step 4: Wire `App.kt`.**
  - Clear: `val target = graph.retainedClear.captureTarget()`, then `stateOwner.withState { TopicScope.collect(index, selection.selected) }`, captured together. Show the dialog with `current = graph.retainedClear.isCurrent(target)`, re-evaluated from `connections.state`. Confirm → `start(target, scope.topics)`.
  - `canClear` = the state is `Connected` and `batch.value !is ClearBatch.Running`.
  - Retry the rest: capture a new target. Disabled when `target.profileId != finished.target.profileId`. Then the same dialog with `topics = finished.leftovers` and `belowSelected = 0`.
  - Copy: scope collection, then `LatestCopy.format` on `Dispatchers.Default`, `Clipboard.setText`, and `notice = LatestCopy.notice(r)`.
  - Clear `selection` on `revision.generation` change and on Clear workspace (existing places).
- [ ] **Step 5: Run** `./gradlew test`. Expected: all pass. Rerun the timing-sensitive `UiBridgeTest` case before treating it as a failure.
- [ ] **Step 6: Commit** `feat(ui): clear retained dialog, batch status and copy latest wiring`.

### Task 8: Broker integration test

**Files:**
- Create: `src/test/kotlin/app/mqttdiscover/publisher/RetainedClearIT.kt` (tag `integration`, HiveMQ CE container, set up like `PublishRoundTripIT`)

- [ ] **Step 1: Write the test** `retained messages under a branch are gone for a fresh subscriber`: publish retained `{"v":1}` to `it/old/a`, `it/old/b/c`, `it/keep`. Run `RetainedClearService` on the topics from `TopicScope.collect(index, ["it/old"])` over the app's own connection (as fed by an `AppGraph`-like rig). Then a new client subscribes to `it/#` and receives only `it/keep`.
- [ ] **Step 2: Run** `./gradlew integrationTest --tests '*RetainedClearIT*'`. Expected: PASS. If it fails, follow the failure; the test stays as written.
- [ ] **Step 3: Run** the full `./gradlew integrationTest` (publish and connection code changed). Expected: all pass. Quote any failure in full.
- [ ] **Step 4: Commit** `test(publisher): bulk retained clear against HiveMQ CE`.

### Task 9: Close-out

- [ ] **Step 1:** `./gradlew check`, then count results in `build/test-results/test/*.xml` and report them.
- [ ] **Step 2:** Update the master plan's backlog entry for this feature to "Implemented on `feat/tree-multi-select-actions`; GUI check open for the user". Commit `docs: tree multi-select actions status`.
- [ ] **Step 3:** Hand over to the user for the GUI check (no desktop automation). Do not merge or push.
