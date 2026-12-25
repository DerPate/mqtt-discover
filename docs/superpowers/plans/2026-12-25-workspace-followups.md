# Workspace follow-ups (B4–B6) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A workspace connects through one function, publishes through one Compose-free module, and keeps all of its screen state in one place, with `workspace` and `publisher` never importing `ui`.

**Architecture:** `WorkspaceRuntime.connect` takes over the pending-subscription rule from `ProfileSessionController`. The publish controllers move from `ui.publish` to `publisher` behind a `Publishing` module with one `StateFlow<PublishState>`. `WorkspaceUiState` moves to `ui.workspace`, owned by a UI-side `WorkspaceScreens` registry instead of the runtime, and takes `TreeActions` in.

**Tech Stack:** Kotlin, Compose Desktop, kotlinx.coroutines, JUnit 5, Gradle (`./gradlew check`, `integrationTest`).

**Spec:** `docs/superpowers/specs/2026-12-25-workspace-followups-design.md` (backlog B4–B6 in `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` §8; follows D51).

## Global Constraints

- No visible change: same dialogs, texts and layout (AGENTS.md: visible changes need mockup, spec, then code).
- Test-first; `./gradlew check` (spotless, detekt, unit tests) passes before every commit. No new detekt baseline entries; `@Suppress` only on the smallest element with a reason (CODING_STANDARDS.md).
- One commit per task, conventional prefixes, branch `refactor/workspace-followups`. No push, no merge.
- MQTT callbacks only offer to the ingress queue; state changes stay on the state owner; results of an old generation are dropped (AGENTS.md architecture rules). Publish tickets and `WorkspaceIntent` checks keep working exactly as now.
- Logging: JBoss Logging only; never log payloads, secrets or property values.
- Manual wiring in `AppGraph`/`WorkspaceRuntime`, constructor injection, no DI framework.
- Tests never touch the user's real config: every `AppGraph` in a test gets a temp `configFile`.
- Use GLOSSARY.md terms ("saved settings", "profile").

## Review Focus

1. **Automatic reconnect does not apply pending subscription edits:** only an explicit Connect does (unchanged rule). Test in Task 1: `pending edits wait through an automatic reconnect`.
2. **A notice raised while its tab is in the background still shows when the tab comes back** (payload file loaded, saved message written). Test in Task 3: `notices raised before anyone listens are delivered`.
3. **Closing a workspace drops its screen state**, also over many open/close cycles, as load runs do. Test in Task 4: `a closed workspace loses its screen state`.
4. **Loading a Recent send into a draft edited meanwhile** still honours the payload ticket, and a load from an older generation is refused. Test in Task 3: `a recent send loads only into the draft it was opened for`.
   *As built:* the ticket is taken when Load is clicked, as before this plan, so a Recent send from an older generation still loads into the current draft. Refusing it would change behaviour and was left out; the test covers the library closing and the draft being replaced.
5. **Clear retained dialog survives a programmatic tab switch** (`-Dmqttdiscover.cycleTabs`). Test in Task 5: `an open Clear retained dialog survives switching tabs`.

---

### Task 1: B4 — the workspace owns "connect this profile"

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceUiState.kt` (drop `session`)
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt` (Connect and the init effect)
- Modify: `src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt` (`notifyWorkspaces`)
- Delete: `src/main/kotlin/app/mqttdiscover/ui/ProfileSessionController.kt`, `src/test/kotlin/app/mqttdiscover/ui/ProfileSessionControllerTest.kt`
- Test: `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt`

**Interfaces:**
- Produces: `fun WorkspaceRuntime.connect(profile: EnvironmentProfile)`; `fun WorkspaceRuntime.profileSaved(before: EnvironmentProfile?, after: EnvironmentProfile?, idle: Boolean)`. `initializeProfile(profile, connect = true)` calls `connect(profile)`.

- [ ] **Step 1: Write the failing tests** in `WorkspaceRuntimeTest`, using `FakeBroker`/`FakeMqttConnection` and reading `workspace.subscriptions.subscriptions.value` for the desired filters. Port every case of `ProfileSessionControllerTest` except `switching profiles drops the pending defaults` (dead since D34: a tab's profile never changes):
  - `subscriptions saved while connected wait for the next Connect`: connect a profile with `a/#`; `profileSaved(old, old.copy(subscriptions = [b/#]), idle = false)`; filters still `a/#`; disconnect; `workspace.connect(new)`; filters `b/#`.
  - `subscriptions saved while idle apply at once`.
  - `the last of several saves wins`.
  - `strip-only edits survive a reconnect when the saved subscriptions did not change`.
  - `deleting the profile leaves nothing pending`.
  - `pending edits wait through an automatic reconnect`: save while connected, drop the transport (`FakeMqttConnection.loseConnection()`), let recovery reconnect; filters unchanged.
  - `the startup connect goes through connect`: `initializeProfile(p, connect = true)` loads `p.subscriptions` and reaches `Connected`.
- [ ] **Step 2: Run** `./gradlew test --tests 'app.mqttdiscover.workspace.WorkspaceRuntimeTest' -q`. Expected: compile failure, `connect`/`profileSaved` unresolved.
- [ ] **Step 3: Implement.** Move the pending state (`pending: List<SubscriptionSpec>?`, guarded by the runtime's existing lock) into `WorkspaceRuntime`. `connect` applies and clears pending, then `connections.connect(profile)`. `profileSaved` keeps the rules of `ProfileSessionController.onSaved`. Callers: the connection bar's `onConnect` calls `workspace.connect(it)`; `notifyWorkspaces` calls `runtime.profileSaved(old, new, idle)`; the `LaunchedEffect(active?.id)` in `App` keeps only `initializeProfile`. Delete `ProfileSessionController` and its test.
- [ ] **Step 4: Run** the same command. Expected: PASS. Then `./gradlew check -q`. Expected: exit 0.
- [ ] **Step 5: Commit** `refactor: the workspace owns connecting and pending subscriptions (B4)`.

### Task 2: B5 — move the Compose-free publish code to `publisher`

**Files:**
- Move from `ui/publish/` to `publisher/` (package `app.mqttdiscover.publisher`): `PublisherController.kt` (with `PublishTarget`, `ResultKind`, `ResultLine`), `PayloadFileController.kt`, `SavedMessagesController.kt` (with `NamePrompt`), `EditorReservation.kt`, `SendResultLine.kt`, `OriginalRows.kt` (with `ReadOnlyPayload`).
- Move to new `publisher/PublishState.kt`: `PublishActions` and `PublishUiState` (renamed `PublishState`) from `ui/publish/PublishPane.kt`; `LibraryMode` and `LibraryRow` from `ui/publish/MessageLibrary.kt`.
- Move tests with them: `PublisherControllerTest`, `PayloadFileControllerTest`, `SavedMessagesControllerTest` from `src/test/.../ui/publish/` to `src/test/.../publisher/`. `PublishPaneUiTest` and `MessageLibraryUiTest` stay (Compose).
- Modify: every importer (App, WorkspaceRuntime, WorkspaceUiState, InspectController, tests, `src/loadtest`).

**Interfaces:**
- Produces: the same classes under `app.mqttdiscover.publisher`; `data class PublishState` with exactly `PublishUiState`'s fields plus `val library: LibraryMode? = null` (unused until Task 3).

- [ ] **Step 1: Write the failing test** `src/test/kotlin/app/mqttdiscover/LayeringTest.kt`: `publisher sources never import ui` reads every `.kt` file under `src/main/kotlin/app/mqttdiscover/publisher` (path relative to the Gradle project dir, `System.getProperty("user.dir")`) and asserts that no line starts with `import app.mqttdiscover.ui`. A second test, `workspace sources never import ui`, is added `@Disabled("until Task 4")`.
- [ ] **Step 2: Run** `./gradlew test --tests 'app.mqttdiscover.LayeringTest' -q`. Expected: it passes (nothing in `publisher` imports `ui` yet). Then move the files and rerun before fixing imports to confirm it fails, naming the moved files that still import `ui.*`.
- [ ] **Step 3: Implement** the move (package line plus imports; no behaviour change). Anything a moved file needs from `ui` (for example a formatting helper) moves with it if Compose-free, or is passed in.
- [ ] **Step 4: Run** `./gradlew check compileLoadtestKotlin -q`. Expected: exit 0, LayeringTest passes.
- [ ] **Step 5: Commit** `refactor: publish controllers move from ui to publisher (B5)`.

### Task 3: B5 — one `Publishing` module per workspace

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/publisher/Publishing.kt`, `src/main/kotlin/app/mqttdiscover/publisher/PayloadFileChooser.kt`
- Create: `src/main/kotlin/app/mqttdiscover/ui/SwingPayloadFileChooser.kt`
- Modify: `AppGraph.kt` (parameter), `Main.kt`, `WorkspaceRuntime.kt`, `WorkspaceUiState.kt`, `ui/App.kt` (Publish tab and the three library dialogs), `ui/inspect/InspectController.kt`, `ui/workspace/WorkspaceHost.kt` (`isDirty`)
- Test: `src/test/kotlin/app/mqttdiscover/publisher/PublishingTest.kt`

**Interfaces:**
- Consumes: Task 2's classes.
- Produces:
  - `interface PayloadFileChooser { suspend fun chooseLoad(): Path?; suspend fun chooseSave(suggested: String): Path?; companion object { val NONE: PayloadFileChooser } }`; `AppGraph(..., val payloadFileChooser: PayloadFileChooser = PayloadFileChooser.NONE)`; `Main` passes `SwingPayloadFileChooser` (wraps `openPayloadFile` and `saveFile(suggested, "Save original payload")` on `Dispatchers.Main`).
  - `class Publishing(...) : PublishActions` built in `WorkspaceRuntime` as `val publishing`, owning the `PublisherController`, `PayloadFileController` and `SavedMessagesController`:
    - `val state: StateFlow<PublishState>` (draft, errors, summary, canSend, result, original, editLimitBytes, editRejected, decodedBytes, conversionError, pendingFile, library)
    - `val recentSends: StateFlow<List<LibraryRow>>` (this workspace's recall entries, formatted as `App` formats them today)
    - `val savedMessages: StateFlow<List<LibraryRow>>`, `val namePrompt: StateFlow<NamePrompt?>`
    - `val notices: Flow<String>` (buffered channel, one collector)
    - `val isDirty: Boolean`
    - `fun setTarget(t: PublishTarget?)`, `fun copyFrom(r: MessageRecord, editBinary: Boolean = false)`, `fun saveOriginal(r: MessageRecord)`
    - `fun loadRecent(id: String): Boolean` (uses `payloadTicket` internally; true when the draft changed), `fun loadSaved(id: String)`, `fun closeLibrary()`
    - `fun renameSaved(id: String)`, `fun deleteSaved(id: String)`, `fun submitName(name: String)`, `fun cancelName()`
    - `PublishActions.openLibrary(mode)` refreshes saved messages for SAVED and sets `state.library`.
  - `WorkspaceUiState` collects `publishing.notices` on `Dispatchers.Main` in the workspace scope into `notice`, and no longer builds `PayloadFileController`/`SavedMessagesController`.

- [ ] **Step 1: Write the failing tests** in `PublishingTest` (no Compose; real `WorkspaceRuntime` from an `AppGraph` with temp config, `FakeBroker`, and a fake `PayloadFileChooser` returning a temp file):
  - `editing the draft shows in the state`.
  - `loading a payload file asks before replacing, and confirming replaces` (`pendingFile` set, then cleared and the draft replaced).
  - `opening Saved messages refreshes them and closing clears the library` (`state.library`).
  - `a recent send loads only into the draft it was opened for`: send, edit the draft, `loadRecent` still loads (same ticket path as today); after a workspace reset (new generation), a stale load returns false.
  - `notices raised before anyone listens are delivered`: save a draft as a named message before collecting, then collect `notices` and get the notice.
  - `recent sends are this workspace's only`: two workspaces, one send each, each `recentSends` has one row.
- [ ] **Step 2: Run** `./gradlew test --tests 'app.mqttdiscover.publisher.PublishingTest' -q`. Expected: compile failure, `Publishing` unresolved.
- [ ] **Step 3: Implement** `Publishing`, the chooser port and its Swing adapter. In `App`: `val publish by workspace.publishing.state.collectAsState()` feeds `PublishPane(publish, workspace.publishing)`; the Recent sends, Saved messages and name-prompt dialogs read `publishing`'s flows and call its functions; `App` keeps `publishTarget(...)` and calls `publishing.setTarget`. `InspectController` takes `publishing` (copy to publisher, save original).
- [ ] **Step 4: Run** the same command, then `./gradlew check compileLoadtestKotlin -q`. Expected: exit 0. `App` collects publish state once (`grep -c "publisher\.\w*\.collectAsState" ui/App.kt` → 0).
- [ ] **Step 5: Commit** `refactor: one Publishing module per workspace (B5)`.

### Task 4: B5 — screen state leaves the runtime

**Files:**
- Move: `workspace/WorkspaceUiState.kt` to `ui/workspace/WorkspaceUiState.kt` (package `app.mqttdiscover.ui.workspace`)
- Create: `src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreens.kt`
- Modify: `WorkspaceRuntime.kt` (drop `val ui`), `ui/workspace/WorkspaceHost.kt`, `ui/App.kt` (takes `ui: WorkspaceUiState`), `ui/tour/*` users of `workspace.ui`, tests using `workspace.ui`
- Test: `src/test/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreensTest.kt`; enable the second `LayeringTest`.

**Interfaces:**
- Produces: `class WorkspaceScreens(registry: WorkspaceRegistry, scope: CoroutineScope) { fun of(runtime: WorkspaceRuntime): WorkspaceUiState }`. It returns the same instance per `WorkspaceId` and drops an entry when its id leaves `registry.state.value.descriptors`. `WorkspaceHost` creates it with `remember` outside `key(workspace.id)` and passes `screens.of(runtime)` to `App`. `WorkspaceUiState(workspace: WorkspaceRuntime)` becomes a public constructor, so tests build it directly.

- [ ] **Step 1: Write the failing tests:**
  - `the same workspace gets the same screen state`.
  - `a closed workspace loses its screen state`: open, `of`, close via the registry, open the profile again; `of` returns a new instance; after 20 open/close cycles the registry holds no entries for closed ids (`WorkspaceScreens.size` is internal, for tests).
  - Remove `@Disabled` from `workspace sources never import ui`.
- [ ] **Step 2: Run** `./gradlew test --tests 'app.mqttdiscover.ui.workspace.WorkspaceScreensTest' --tests 'app.mqttdiscover.LayeringTest' -q`. Expected: compile failure for `WorkspaceScreens`; LayeringTest fails naming `WorkspaceRuntime.kt` and `WorkspaceUiState.kt`.
- [ ] **Step 3: Implement** the move and the registry. Update `WorkspaceRuntimeTest`'s isolation test and other tests to build `WorkspaceUiState(workspace)` themselves.
- [ ] **Step 4: Run** the same command, then `./gradlew check compileLoadtestKotlin -q`. Expected: exit 0; `grep -rn "^import app.mqttdiscover.ui" src/main/kotlin/app/mqttdiscover/workspace src/main/kotlin/app/mqttdiscover/publisher` prints nothing.
- [ ] **Step 5: Commit** `refactor: screen state belongs to the UI, not the workspace runtime (B5)`.

### Task 5: B6 — tree actions join the workspace's screen state

**Files:**
- Modify: `ui/workspace/WorkspaceUiState.kt` (`val tree = TreeActions(...)` on the workspace scope, notices into `notice`), `ui/App.kt` (drop the `remember(workspace) { TreeActions(...) }`, use `ui.tree`)
- Test: `src/test/kotlin/app/mqttdiscover/ui/workspace/WorkspaceHostUiTest.kt`

**Interfaces:**
- Consumes: Task 4's `WorkspaceScreens`.
- Produces: `WorkspaceUiState.tree: TreeActions`.

- [ ] **Step 1: Write the failing test** `an open Clear retained dialog survives switching tabs` in `WorkspaceHostUiTest`: two tabs, a retained message on tab A, `screens.of(a).tree.clearRetained(setOf(topic))`, wait until `dialog != null`, `registry.select(b)`, wait for idle, `registry.select(a)`, assert `screens.of(a).tree.dialog != null`.
- [ ] **Step 2: Run** `./gradlew test --tests 'app.mqttdiscover.ui.workspace.WorkspaceHostUiTest' -q`. Expected: compile failure, `tree` unresolved. Record in the ledger that RED is a compile failure: before the move the dialog state sits in `App`'s `remember`, where no test can reach it.
- [ ] **Step 3: Implement** the move; `TreeActions` keeps its constructor and runs on `workspace.scope` instead of the composition scope.
- [ ] **Step 4: Run** the same command, then `./gradlew check -q`. Expected: exit 0.
- [ ] **Step 5: Commit** `refactor: tree actions live with the workspace's screen state (B6)`.

### Task 6: Record and verify

**Files:**
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` (D52 row before O1; backlog entry "Architecture review follow-ups" marked implemented, with B6 noted as not a verified bug unless the user's GUI check reproduced one)
- Modify: `openwiki/` through the OpenWiki tools only.

- [ ] **Step 1:** Add D52: "`WorkspaceRuntime.connect` is the only way to connect a workspace and applies pending subscription edits; publishing is one `Publishing` module in `publisher`; per-workspace screen state lives in `ui.workspace.WorkspaceUiState`, owned by `WorkspaceScreens`; `workspace` and `publisher` never import `ui` (LayeringTest)."
- [ ] **Step 2:** Run `./gradlew check -q`, then `./gradlew integrationTest -q` (connection and publish code changed). Expected: both exit 0; count results from `build/test-results/*/*.xml`, 0 failures.
- [ ] **Step 3:** Refresh the wiki locally (`openwiki_begin` … `openwiki_finish`): architecture overview, workspace runtime and tabs, publishing and outcomes, recent sends and saved messages, profiles (subscriptions on save).
- [ ] **Step 4: Commit** `docs: record D52 workspace follow-ups` and `docs: refresh wiki for workspace follow-ups`.
