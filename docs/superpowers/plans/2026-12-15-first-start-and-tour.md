# First Start and Feature Tour Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** While no profile is saved, show a welcome card that offers **Create a profile** or **Take the tour**; the tour spotlights seven regions of the main window, on sample data from the welcome card and on the current workspace from About.

**Architecture:** A pure `TourController` owns the step and how the tour ends. `TourOverlay` wraps the window content in Reveal (`com.svenjacobs.reveal`) and hands out a `Modifier` per `TourStop` through the `LocalTourTarget` composition local, so `WorkspaceTabs` and `AppWindowContent` mark their regions without knowing the library. The sample data comes from `SampleBroker`, an in-process `MqttConnectionFactory` used only by a temporary workspace bound to `TourSample.profile`, which is never stored and closes when the tour ends.

**Tech Stack:** Kotlin 2.4.21, Compose Multiplatform 1.12.2 (desktop), Reveal 5.2.3 (MIT), JUnit 5 + `runComposeUiTest`.

**Spec:** `mqtt-discover-design-spec.md` §14 "First start and tour (D45)"; decision D45 in `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`; approved mockup `mockup/layout-mockup.html#first-start` (`TOUR` array for the copy).

## Global Constraints

- Tour copy, step order and button labels are the mockup's `TOUR` array and welcome card, verbatim (spec §14, D45).
- "Not a wizard: profile setup stays the single dialog" (D45). Create a profile opens the existing `ProfilesDialogWindow`.
- "Nothing about the tour is stored" (spec §14): no flag, no sample tab in `ProfilesDocument.workspaces`.
- The sample workspace "never connects" to a network: `SampleBroker` opens no socket.
- `SampleBroker` callbacks only call `ConnectionListener.onMessage` / `onConnectionLost` (architecture rule: callbacks only enqueue).
- No logging of payloads; `SampleBroker` logs nothing.
- Reveal is kept only if Task 1's headless test passes on desktop (D45). If Reveal cannot meet a Task 1 assertion, stop and ask (master plan §2); do not work around it.
- New dependency: run `./gradlew suggestRuntimeModules` and update `nativeDistributions.modules(...)` if it names a new module.
- `./gradlew check` passes before every commit; no detekt baseline growth.

## Review Focus

1. Profiles saved while the sample workspace is open (user clicks Create a profile on the last step, saves): the sample workspace must still close and must never appear in the saved `workspaces` list. Test in Task 4.
2. Window narrower than the tour card (minimum window 960×600, tree folded to a rail): every card stays fully inside the window. Test in Task 1 (`card stays inside a 960x600 window`).
3. Esc or Skip on the first step from the welcome card: sample workspace closes, welcome card is back, no profile dialog. Test in Task 4.
4. Tour started from About while connected and a Publish draft is dirty: the tour switches to Publish and back without touching the draft or connection, and returns to the tab that was open before. Test in Task 3.
5. Tour from About with the topic tree folded: the Topic tree stop spotlights the rail, the card is still readable. Covered by Task 1's in-window assertion; no extra test.

---

### Task 1: Tour controller, overlay and Reveal on desktop (gate)

**Files:**
- Modify: `gradle/libs.versions.toml` (version `reveal = "5.2.3"`, library `reveal-core = { module = "com.svenjacobs.reveal:reveal-core", version.ref = "reveal" }`), `build.gradle.kts` (`implementation(libs.reveal.core)`)
- Create: `src/main/kotlin/app/mqttdiscover/ui/tour/TourStop.kt`, `TourController.kt`, `TourOverlay.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/tour/TourControllerTest.kt`, `TourOverlayUiTest.kt`

**Interfaces:**
- Produces:
  - `enum class TourStop(val title: String, val text: String, val tab: RightTab?)` with entries in order `WORKSPACES, CONNECTION, SUBSCRIPTIONS, TREE, INSPECT, PUBLISH, STATUS`; `title`/`text` from the mockup `TOUR` array; `tab` is `RightTab.INSPECT` for INSPECT, `RightTab.PUBLISH` for PUBLISH, else `null` (`RightTab` from `RightPane.kt`).
  - `enum class TourOrigin { WELCOME, ABOUT }`
  - `enum class TourEnd { DONE, SKIPPED, CREATE_PROFILE }`
  - `class TourController(private val onEnd: (TourOrigin, TourEnd) -> Unit)` with Compose-observable `val running: Boolean`, `val origin: TourOrigin?`, `val step: TourStop?`, `val index: Int`, and `fun start(origin: TourOrigin)`, `fun next()`, `fun back()`, `fun skip()`, `fun done()`, `fun createProfile()`.
  - `val LocalTourTarget: ProvidableCompositionLocal<(TourStop) -> Modifier>` (default `{ Modifier }`) and `fun Modifier.tourTarget(stop: TourStop): Modifier` (composable-read of the local).
  - `@Composable fun TourOverlay(controller: TourController, content: @Composable () -> Unit)`

- [ ] **Step 1: Write `TourControllerTest`**

```kotlin
@Test fun `walks seven stops in order and ends with done`()        // start(ABOUT): step == WORKSPACES, index 0; next() x6 -> STATUS; next() on last is a no-op; done() -> onEnd(ABOUT, DONE), running == false, step == null
@Test fun `back on the first stop does nothing`()
@Test fun `skip ends from any stop`()                               // start(WELCOME); next(); skip() -> onEnd(WELCOME, SKIPPED)
@Test fun `create profile is offered only from the welcome card`()  // start(ABOUT); go to last; createProfile() is ignored (no onEnd); start(WELCOME); last; createProfile() -> onEnd(WELCOME, CREATE_PROFILE)
@Test fun `start while running restarts at the first stop`()
```

- [ ] **Step 2: Run** `./gradlew test --tests '*TourControllerTest*'` — FAIL (unresolved `TourController`).
- [ ] **Step 3: Implement `TourStop.kt` and `TourController.kt`** — state in `mutableStateOf`; `onEnd` called once per tour.
- [ ] **Step 4: Run** the same — PASS.
- [ ] **Step 5: Write `TourOverlayUiTest`** with a test layout of seven 200×80 dp boxes, each `Modifier.tourTarget(stop)`, inside `TourOverlay(controller)`:

```kotlin
@Test fun `card shows the stop and moves with Next and Back`()       // start(ABOUT): "Step 1 of 7", "Workspaces", Back disabled; click "Next" -> "Step 2 of 7", "Connection bar"; "Back" -> "Step 1 of 7"
@Test fun `last stop shows Done, and Create a profile only from the welcome card`() // ABOUT: "Done" exists, "Create a profile" does not, "Skip tour" does not; WELCOME: both "Done" and "Create a profile"
@Test fun `Escape skips and arrow keys move`()                        // key events on the card: ArrowRight -> step 2; ArrowLeft -> step 1; Escape -> onEnd(_, SKIPPED), no card
@Test fun `card stays inside a 960x600 window`()                     // 960x600 root, targets at the four corners and one 960-wide strip at the bottom; for every stop the card's bounds (testTag "tour-card") lie within the root bounds
@Test fun `targets underneath do not receive clicks while the tour runs`() // clickable box counter stays 0 after clicking its center during the tour
```

- [ ] **Step 6: Run** `./gradlew test --tests '*TourOverlayUiTest*'` — FAIL (unresolved `TourOverlay`).
- [ ] **Step 7: Implement `TourOverlay.kt`** — `rememberRevealState()`; `Reveal(revealState, onOverlayClick = {}, onRevealableClick = {}, overlayContent = { key -> TourCard(...) })`; provide `LocalTourTarget` as `{ stop -> Modifier.revealable(key = stop) }` inside `Reveal`'s content scope; `LaunchedEffect(controller.step)` calls `revealState.reveal(step)` or `hide()`. `TourCard` (testTag `"tour-card"`, 330 dp wide, `Tokens.panel`, the mockup's text and dots): "Step N of 7", title, text, dots, **Skip tour** (link, not on last stop), **Back**, **Next** / **Done** / **Create a profile** (primary); focus requested on show; `onPreviewKeyEvent` for Escape/ArrowLeft/ArrowRight. Placement: below the target, else above, else right, else left, clamped 8 dp inside the window (the mockup's `showTourStep` rule). Use `ToolButton` from `Controls.kt` for buttons.
- [ ] **Step 8: Run** `./gradlew test --tests '*TourOverlayUiTest*'` — PASS. **If Reveal cannot satisfy an assertion (no overlay in the headless desktop scene, clicks pass through, focus or key events never reach the card), stop and report to the user with the failing output** (D45: then ShowcaseLayoutCompose or an own overlay, the user's choice).
- [ ] **Step 9: Run** `./gradlew suggestRuntimeModules`; update `nativeDistributions.modules(...)` in `build.gradle.kts` only if a module is added.
- [ ] **Step 10: Commit** `feat(tour): tour controller and spotlight overlay on Reveal (D45)` — then `./gradlew check` must pass first.

### Task 2: Sample broker and the temporary tour workspace

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/tour/SampleBroker.kt`, `src/main/kotlin/app/mqttdiscover/tour/TourSample.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/AppGraph.kt`, `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRegistry.kt`
- Test: `src/test/kotlin/app/mqttdiscover/tour/SampleBrokerTest.kt`, `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRegistryTest.kt`

**Interfaces:**
- Produces:
  - `object TourSample { const val PROFILE_ID = "tour-sample"; val profile: EnvironmentProfile }` — name `"Tour · sample data"`, host `"localhost"`, port 1883, clientId `"mqtt-discover-tour"`, `MqttVersion.V5`, `SecurityMode.NONE`, trust/identity/username `null`, subscriptions `[SubscriptionSpec("#", Qos.AT_MOST_ONCE)]`.
  - `class SampleBroker(private val intervalMillis: Long = 250) : MqttConnectionFactory` — `connect()` returns `ConnectResult.Connected` with MQTT 5 capabilities; `subscribe` grants every spec, then delivers one retained record for every sample topic matching the filter, then a live record every `intervalMillis` while connected; `publish` returns the success outcome; `disconnect` stops deliveries. Sample topics (40, like the mockup's `TOPICS`): `plant/line-{1,2,3}/press/{temp,state}`, `plant/line-{1,2,3}/conveyor/speed`, `plant/line-{1,2,3}/robot/arm-{1,2}/pose`, `plant/status` (16 under `plant/`) and `fleet/truck-{01..12}/{gps,fuel}` (24); small JSON payloads like the mockup's `genPayload`.
  - `AppGraph(..., sampleFactory: MqttConnectionFactory = SampleBroker())`; `createWorkspace(profileId)` uses `sampleFactory` when `profileId == TourSample.PROFILE_ID`.
  - `WorkspaceRegistry.openSample(): WorkspaceRuntime` — opens (or focuses) the workspace for `TourSample.PROFILE_ID` regardless of saved profiles and capacity; `WorkspaceRegistryState.descriptors` includes it.

- [ ] **Step 1: Write `SampleBrokerTest`**

```kotlin
@Test fun `connects without a network and grants subscriptions`()   // Connected; subscribe(["#"]) -> all Granted
@Test fun `delivers one retained message per sample topic, then live ones`() // after subscribe("plant/#"): first 16 records retained, one per `plant/` topic; within 2 s with intervalMillis=20 a non-retained record arrives
@Test fun `stops delivering after disconnect`()                     // count after disconnect + 200 ms stays equal
@Test fun `publish succeeds and delivers nothing`()
```

- [ ] **Step 2: Run** `./gradlew test --tests '*SampleBrokerTest*'` — FAIL (unresolved).
- [ ] **Step 3: Implement `SampleBroker` and `TourSample`** — deliveries on a coroutine in a scope owned by the connection (cancelled on `disconnect`), each calling only `listener.onMessage`; record construction as in `FakeMqttConnection.emit`.
- [ ] **Step 4: Run** — PASS.
- [ ] **Step 5: Add to `WorkspaceRegistryTest`**

```kotlin
@Test fun `the sample workspace opens with no saved profiles and is focused when opened again`()
@Test fun `the sample workspace opens even when four workspaces are open`()
```

and to an `AppGraph`-level test (new `src/test/kotlin/app/mqttdiscover/tour/TourWorkspaceTest.kt`):

```kotlin
@Test fun `the sample workspace receives sample topics without the real connection factory`() // AppGraph with FakeBroker as connectionFactory; openSample(); initializeProfile(TourSample.profile, connect = true); processed > 0 within 5 s; FakeBroker.connections is empty
```

- [ ] **Step 6: Run** — FAIL; **Step 7: Implement** `openSample` and the `sampleFactory` switch; **Step 8: Run** — PASS.
- [ ] **Step 9: Commit** `feat(tour): sample broker and temporary tour workspace (D45)` after `./gradlew check`.

### Task 3: Tour targets in the main window, and Take the tour in About

**Files:**
- Modify: `ui/workspace/WorkspaceTabs.kt` (root `Row` gets `.tourTarget(WORKSPACES)`), `ui/AppWindow.kt` (`AppWindowContent`: top bar box CONNECTION, subscriptions box SUBSCRIPTIONS, left pane TREE, right pane INSPECT and PUBLISH, status box STATUS — both INSPECT and PUBLISH mark the right pane: `Modifier.tourTarget(INSPECT).tourTarget(PUBLISH)`), `ui/App.kt`, `ui/about/AboutDialog.kt`, `ui/workspace/WorkspaceHost.kt` (wrap the host `Column` in `TourOverlay`, own the `TourController`, provide it through a new `LocalTourController`)
- Test: `src/test/kotlin/app/mqttdiscover/ui/about/AboutUiTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/tour/TourInAppUiTest.kt`

**Interfaces:**
- Consumes: Task 1 (`TourController`, `TourOverlay`, `tourTarget`, `TourStop.tab`).
- Produces: `val LocalTourController: ProvidableCompositionLocal<TourController?>` (in `TourOverlay.kt`, default `null`); `AboutDialogContent(..., onTakeTour: (() -> Unit)? = null)` showing a link **Take the tour** under the one-line description.

- [ ] **Step 1: Write tests**

```kotlin
// AboutUiTest
@Test fun `Take the tour closes About and starts the tour`() // click "Take the tour" -> callback called once
// TourInAppUiTest (WorkspaceHost with one connected FakeBroker profile, 1366x700)
@Test fun `tour from About visits Inspect and Publish and returns to the open tab`() // set a dirty draft topic "plant/cmd", right tab Publish; start(ABOUT); Next to INSPECT -> Inspect pane shown; Next -> Publish shown; Done -> Publish tab still selected, draft topic "plant/cmd", connection still Connected
@Test fun `every stop has a target in the main window`() // walk all seven stops with Next: each title shows and no exception (Reveal's reveal() throws IllegalArgumentException for a key no composable registered)
```

- [ ] **Step 2: Run** `./gradlew test --tests '*AboutUiTest*' --tests '*TourInAppUiTest*'` — FAIL.
- [ ] **Step 3: Implement** — `App` remembers `ui.rightTab` at tour start and, on `controller.step?.tab`, sets it; restores it when `controller.running` turns false. About: `onTakeTour = { aboutOpen = false; LocalTourController.current?.start(TourOrigin.ABOUT) }`.
- [ ] **Step 4: Run** — PASS. **Step 5: Commit** `feat(tour): tour stops in the main window and Take the tour in About (D45)` after `./gradlew check`.

### Task 4: Welcome card on first start, and the tour on sample data

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/workspace/WelcomeCard.kt`
- Modify: `ui/workspace/WorkspaceHost.kt` (`NoWorkspace` shows `WelcomeCard` when `document.doc.profiles.isEmpty()` and `loadResult` is neither `Malformed` nor `Unsupported`; `storeTabs` drops the `TourSample.PROFILE_ID` descriptor; tour end handling), `ui/ProfilesEditing.kt` (`ProfilesDialogWindow(..., startWithImport: Boolean = false)`), `ui/profiles/ProfilesDialog.kt` (`ProfilesDialogContent(..., startWithImport: Boolean = false)` runs the existing import action once on first composition), `ui/App.kt` (`active` falls back to `TourSample.profile` when `workspace.profileId == TourSample.PROFILE_ID`; the sample initializes with `connect = true`)
- Test: `src/test/kotlin/app/mqttdiscover/ui/workspace/WelcomeCardUiTest.kt`, `WorkspaceHostUiTest.kt`

**Interfaces:**
- Consumes: Task 2 (`openSample`, `TourSample`), Task 3 (`LocalTourController`, `TourOrigin`, `TourEnd`).
- Produces: `@Composable internal fun WelcomeCard(onCreateProfile: () -> Unit, onTakeTour: () -> Unit, onImport: () -> Unit)` with the mockup's copy verbatim ("Welcome to MQTT Discover", both choice titles and descriptions, "Have a profiles file from a colleague? Import profiles… · The tour stays available in About (ⓘ).").

Tour end from WELCOME: close the sample workspace (`registry.close`), then `CREATE_PROFILE` opens the profile dialog; `DONE`/`SKIPPED` leave the window on the welcome card.

- [ ] **Step 1: Write tests**

```kotlin
// WelcomeCardUiTest
@Test fun `shows both choices and the import link`()                       // texts verbatim; each click calls its callback once
// WorkspaceHostUiTest (temp dir, FakeBroker, no profiles saved)
@Test fun `first start shows the welcome card`()                           // "Welcome to MQTT Discover" exists
@Test fun `no welcome card once a profile exists or the profile file is broken`() // with one profile and no tab: absent; with ProfileLoadResult.Malformed: absent, ConfigErrorBanner present
@Test fun `tour from the welcome card runs on sample data and closes it`() // click "Take the tour": a tab "Tour · sample data" opens, processed > 0 within 5 s, "Step 1 of 7"; Escape -> no descriptors left, welcome card back
@Test fun `Create a profile on the last stop closes the sample and opens the profile dialog`() // to step 7, click "Create a profile": descriptors empty, profile dialog open flag set (assert via the dialog's title node or an exposed test hook already used by existing tests)
@Test fun `the sample workspace is never stored`()                         // during the tour, document.doc.workspaces contains no "tour-sample"
```

- [ ] **Step 2: Run** `./gradlew test --tests '*WelcomeCardUiTest*' --tests '*WorkspaceHostUiTest*'` — FAIL.
- [ ] **Step 3: Implement** `WelcomeCard` (600 dp max width, centered; primary choice uses `Tokens.accent`; layout as the mockup), the `NoWorkspace` switch, `startWithImport`, the `App` fallback, `storeTabs` filter and the tour-end handling.
- [ ] **Step 4: Run** — PASS.
- [ ] **Step 5: Commit** `feat(tour): welcome card on first start and the tour on sample data (D45)` after `./gradlew check`.

### Task 5: Verification and status

- [ ] **Step 1:** `./gradlew check` and `./gradlew test`; count results from `build/test-results/test/*.xml`; quote any failure in full (rerun `UiBridgeTest` "20_000 new top-level topics" once before calling it a regression).
- [ ] **Step 2:** `./gradlew integrationTest` (AppGraph and workspace creation changed).
- [ ] **Step 3:** Headless screenshots through `ImageComposeScene` at 1366×700 and 960×600 for the welcome card and stops 2, 4 and 6, compared by eye with the mockup; no desktop automation. The user does the GUI check in the real window.
- [ ] **Step 4:** Master plan status board: add the D45 implementation line with test counts; commit `docs: D45 first start and tour implemented`.
