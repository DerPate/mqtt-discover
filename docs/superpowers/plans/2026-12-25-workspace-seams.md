# Workspace seams (architecture review 1–3) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move three pieces of orchestration out of `ui/App.kt` into modules that can be tested without Compose. Nothing visible changes.

**Architecture:** Three changes:
1. A `WorkspaceView` module pairs each state-owner command with a UI refresh.
2. An `InspectController` owns the inspected topic's search, view mode and folds, and drives `PayloadJobs`/`CompareJobs`. It replaces four `LaunchedEffect`s and the anonymous `InspectActions`.
3. `ProfilesDocument` becomes `Settings`, and `AppDocument` becomes `SavedSettings`: it moves to `profiles` and becomes the only writer of the settings file (`profiles.json`; terms in `GLOSSARY.md`). `AppGraph` owns it, and profile names are derived from it instead of being kept in sync by hand.

All three are refactors: existing UI tests must keep passing unchanged, apart from the constructor and parameter changes named in each task.

**Tech Stack:** Kotlin, Compose Desktop, kotlinx.coroutines, JUnit 5 / kotlin.test, the existing `FakeBroker`/`FakeMqttConnection`.

**Spec:** the architecture review of 2026-12-25 (candidates 1–3; report in the conversation, not in the repo). Candidates 4–6 are in the master plan backlog (§8, "Architecture review follow-ups").

## Global Constraints

- Branch `refactor/workspace-seams` from `main`; one commit per task, prefix `refactor:` (`docs:` for Task 7). Don't push.
- `./gradlew check` passes before every commit; no new detekt findings and no baseline growth (`CODING_STANDARDS.md`).
- Single state owner: every state change still goes through `StateOwner` commands (`post`), and nothing in this plan reads index or history outside `withState`.
- No visible change: same texts, notices, dialogs and timings. In particular the notices "Topic copied.", "Diff copied.", "Copied N bytes from the original payload." stay word for word.
- The tour's sample workspace (`TourSample.PROFILE_ID`) never writes to the saved settings (D45): no tabs, no tree layout.
- Never write over a settings file that failed to load (`Malformed`, `Unsupported`). Only "Save profiles" quarantines a broken file first (existing behavior).
- Logging: JBoss `Logger`, log `e.message`, never the contents of the saved settings.
- Tests use `@TempDir`, never the real `~/.config/mqtt-discover`.

## Review Focus

1. **Switching back to a tab:** the payload of the selected topic shows again at once (today `LaunchedEffect`s rerun on entry). `InspectController.follow()` must show on its first emission even when nothing changed. Test in Task 2: `follow restarted shows the current message again`.
2. **Changing topic while in Changes:** the mode resets to Formatted *and* the comparison stops, in that order, with no comparison started for the new topic. Test in Task 2: `a new topic while in Changes resets to Formatted and stops comparing`.
3. **A background tab does no payload work:** with no follower (App not composed), new messages on the selected topic do not decode. Test in Task 2: `without a follower nothing is decoded`.
4. **Broken settings file:** the theme, window size and tabs are not written over a `Malformed` or `Unsupported` file, and "Save profiles" still quarantines and then writes. Tests in Task 5.
5. **Profile names read from background threads** (`PublishService`, `RetainedClearService`, identity gate): after "Save profiles" renames a profile, the next lookup returns the new name without any composable running. Test in Task 6: `a renamed profile is known at once without composition`.

---

### Task 1: `WorkspaceView`: one place that changes the view and republishes it

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceView.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt` (add `val view`)
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt` (lines ~159–177, 209–268, 339–355: every `workspace.stateOwner.X(); workspace.uiBridge.refresh()` pair, `revisions` collection and `reportDisplayed`)
- Test: `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceViewTest.kt`

**Interfaces:**
- Produces, in `app.mqttdiscover.workspace`:

```kotlin
class WorkspaceView internal constructor(owner: StateOwner, bridge: UiBridge) {
    val revisions: StateFlow<UiRevision>
    fun select(path: String?)
    fun setExpanded(path: String, expanded: Boolean)
    fun collapseAll()
    fun setTopicQuery(text: String)
    fun pin(receiveId: Long)
    fun followLatest()
    fun setBase(receiveId: Long)
    fun clearBase()
    fun reportDisplayed(revision: Long, displayedNanos: Long)
}
// WorkspaceRuntime: val view: WorkspaceView
```

- [ ] **Step 1: Write the failing tests.** Build the graph with `RuntimeLimits(flushIntervalMs = 1000)` so that only an explicit refresh publishes within 300 ms. Reuse the `graph()`/`connect()` helpers from `WorkspaceRuntimeTest`.
  - `select publishes the selection without waiting for the next tick`: emit `a/topic`, wait for `totalMessages == 1L`, call `view.select("a/topic")`, then `withTimeout(300) { view.revisions.first { it.selection?.path == "a/topic" } }`.
  - `expanding, collapsing and the topic query republish at once`: emit `a/b/c`; `setExpanded("a", true)` → the rows contain `a/b` within 300 ms; `collapseAll()` → rows are `["a"]`; `setTopicQuery("c")` → `topicQuery.text == "c"`.
  - `pin and base republish at once`: emit two messages on `a/topic`, select it, `pin(<older receiveId>)` → `selection.pinned`; `followLatest()` → not pinned; `setBase(id)` → `selection.base != null`; `clearBase()` → `base == null`. Each check uses a 300 ms timeout.
- [ ] **Step 2: Run** `./gradlew test --tests "app.mqttdiscover.workspace.WorkspaceViewTest"`. Expected: compilation fails, because `view` and `WorkspaceView` don't exist.
- [ ] **Step 3: Implement `WorkspaceView`.** Each command is the `StateOwner` call followed by `bridge.refresh()`. `reportDisplayed` delegates to the bridge. Add `val view = WorkspaceView(stateOwner, uiBridge)` to `WorkspaceRuntime` after `uiBridge`.
- [ ] **Step 4: Switch `App.kt` to `workspace.view`** for all 8 pairs, the `revisions` collection, `reportDisplayed` and the `revisions.value.selection` reads in the inspect actions. Leave `TreeActions(workspace.stateOwner, …)`, `ExportController.count` and `WorkspaceRuntime.clearWorkspace` as they are: those only read through `withState`, or already pair the calls in one place.
- [ ] **Step 5: Run** `./gradlew test --tests "app.mqttdiscover.workspace.*" --tests "app.mqttdiscover.ui.*"`. Expected: PASS.
- [ ] **Step 6: Run** `./gradlew check`, then commit `refactor: pair view commands with a refresh in WorkspaceView`.

---

### Task 2: `InspectController`: the inspected topic as a module

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/inspect/InspectController.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/inspect/InspectControllerTest.kt`

The class lives in `ui.inspect` next to `InspectActions` and `JsonFoldState`, like `ExportController` and `PayloadFileController`. Moving controllers out of `ui` is backlog item B5.

**Interfaces:**
- Consumes: `WorkspaceView` (Task 1); `PayloadJobs.show/find/wrap/view/search`; `CompareJobs.show/stop/view`; `PublisherController.copyFrom(r, editBinary = true)` and `prepareRetainedClear(topic)`.
- Produces:

```kotlin
class InspectController(
    private val view: WorkspaceView,
    private val payloadJobs: PayloadJobs,
    private val compareJobs: CompareJobs,
    private val publisher: PublisherController,
    private val scope: CoroutineScope,
    private val showPublish: () -> Unit,
    private val openExport: (ExportScope) -> Unit,
    private val saveOriginal: (MessageRecord) -> Unit,
    private val notify: (String) -> Unit,
    private val copyText: (String) -> Unit = Clipboard::setText,
) : InspectActions {
    var query: String            // Compose state, private set
    var viewMode: ViewMode       // Compose state, private set
    val folds: JsonFoldState
    /** Drives the payload and compare jobs from the selection until cancelled; App runs it while it is composed. */
    suspend fun follow()
}
```

`follow()` collects `view.revisions.map { it.selection }`, keeping an emission when `path`, `selectionRevision` or `compareRevision` changes. On each kept emission, and always on the first one:
- **New path** (compared with the last inspected path, which survives restarts of `follow`): reset `query` to `""`, `viewMode` to `FORMATTED` and `folds`, stop the comparison, then call `payloadJobs.find(query)`.
- **Path or `selectionRevision` changed, or first emission:** call `payloadJobs.show(shown, viewMode, selectionRevision)`.
- **`viewMode == CHANGES` and path or `compareRevision` changed, or first emission:** call `compareJobs.show(shown, compareWith, if (base != null) BASE else PREVIOUS, compareRevision)`.

`setMode(m)` sets `viewMode`, calls `payloadJobs.show` for the current selection, and then calls `compareJobs.show` (`m == CHANGES`) or `compareJobs.stop()`. `find(q)` sets `query` and calls `payloadJobs.find(q)`. Pin, follow-latest and base go through `view`. Copy, export and hand-off do exactly what App does today (App.kt lines 211–267), with `copyText`, `notify` and `showPublish` in place of `Clipboard`, `ui.notice` and `ui.rightTab`.

- [ ] **Step 1: Write the failing tests.** Use a real workspace from `AppGraph(configFile = dir.resolve("profiles.json"), reportPath = null, connectionFactory = FakeBroker())`. Build the controller from the workspace's `view`, `payloadJobs`, `compareJobs` and `publisher`, with recording lambdas for the rest, and run `follow()` in `launch` inside `runBlocking`. Tests:
  - `a new topic resets search, mode and folds; the same topic keeps them`: select `a/topic`, `find("needle")`, `setMode(RAW)`, `folds.folds = JsonFolds.COLLAPSED`. Select `b/topic`, then `a/topic` again: `query == ""`, `viewMode == FORMATTED`, `folds.folds == JsonFolds()`. Then cancel and restart `follow()` with no selection change: the values set before are kept.
  - `the selected message is shown and a newer one replaces it`: `payloadJobs.view` reaches `Ready` for the first record, then for the second after a new emit on the same topic.
  - `follow restarted shows the current message again`: wait for `Ready`, cancel `follow`, call `payloadJobs.show(null, FORMATTED, 0)` to blank it, restart `follow` → `Ready` again.
  - `Changes compares with the previous message, or with the base when one is set`: two messages, `setMode(CHANGES)` → `compareJobs.view` is `Ready(against = PREVIOUS)`; `setBase(older receiveId)` → `Ready(against = BASE)`.
  - `a new topic while in Changes resets to Formatted and stops comparing`: in Changes, select another topic → `viewMode == FORMATTED` and `compareJobs.view` is `None`.
  - `without a follower nothing is decoded`: select `a/topic` with no `follow` running and emit a message → `payloadJobs.view` stays at its initial `None` for 500 ms.
  - `copy topic and copy all go through the clipboard port`: `copyTopic()` records `"a/topic"` and notifies `"Topic copied."`. `copyAll()` records the payload text and notifies `"Copied 1 bytes from the original payload."`, matching `grouped()` for a one-byte payload.
  - `copy to publisher hands off and shows Publish`: `copyToPublisher(r)` sets `publisher.draft` to the record's topic and calls `showPublish` once.
- [ ] **Step 2: Run** `./gradlew test --tests "app.mqttdiscover.ui.inspect.InspectControllerTest"`. Expected: compilation fails, because `InspectController` doesn't exist.
- [ ] **Step 3: Implement `InspectController`** as described above.
- [ ] **Step 4: Run** the same test. Expected: PASS.
- [ ] **Step 5: Run** `./gradlew check`, then commit `refactor: add InspectController for the inspected topic`.

---

### Task 3: Wire `InspectController` into the workspace and App

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceUiState.kt`: remove `query`, `viewMode`, `jsonFolds`, `inspectedPath`, `onInspectionPath`; add `val inspector`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt`: delete the four `LaunchedEffect`s (lines ~195–208) and the anonymous `InspectActions` (~209–269); add `LaunchedEffect(workspace) { ui.inspector.follow() }`; pass `actions = ui.inspector`, `mode = ui.inspector.viewMode`, `query = ui.inspector.query`, `foldState = ui.inspector.folds` to `InspectPane`
- Modify: `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt`, test `inspection controls and export dialogs belong to their workspace`

**Interfaces:**
- Consumes: `InspectController` (Task 2).
- Produces: `WorkspaceUiState.inspector: InspectController`. It is built with `showPublish = { rightTab = RightTab.PUBLISH }`, `openExport = exports::open`, `saveOriginal = payloadFiles::saveOriginal`, `notify = { notice = it }` and `scope = workspace.scope`.

- [ ] **Step 1: Change the workspace-isolation test first** so it uses `a.ui.inspector.find("needle")`, `setMode(RAW)` and `folds`, and checks that `b.ui.inspector` keeps its defaults. Drop the `onInspectionPath` calls, which Task 2's tests now cover.
- [ ] **Step 2: Run** `./gradlew test --tests "app.mqttdiscover.workspace.WorkspaceRuntimeTest"`. Expected: compilation fails, because `inspector` doesn't exist.
- [ ] **Step 3: Make the changes to `WorkspaceUiState` and `App.kt`** listed under Files. Check with `grep -n "LaunchedEffect" src/main/kotlin/app/mqttdiscover/ui/App.kt` that none of the remaining effects mentions `payloadJobs` or `compareJobs`.
- [ ] **Step 4: Run** `./gradlew test`. Expected: PASS, including `InspectPaneUiTest`, `ChangesViewUiTest`, `WorkspaceHostUiTest`, `TourInAppUiTest` and `JsonFolding*` (unchanged). If `UiBridgeTest` "20_000 new top-level topics … under 50 ms" fails, rerun it once before treating it as a regression.
- [ ] **Step 5: Run** `./gradlew check`, then commit `refactor: inspect state and jobs move from App to InspectController`.

---

### Task 4: Rename `ProfilesDocument` to `Settings` and `ProfileStore` to `SettingsStore`

The data class is the content of the saved settings (see `GLOSSARY.md`), not a document of profiles. This is a pure rename: the JSON format, the field names and `CURRENT_SCHEMA_VERSION` stay the same, because Jackson writes property names, not class names.

**Files:**
- Rename: `src/main/kotlin/app/mqttdiscover/profiles/ProfilesDocument.kt` → `Settings.kt`, class `ProfilesDocument` → `Settings`
- Modify: `ProfileLoadResult.Loaded(val doc: ProfilesDocument)` → `Loaded(val settings: Settings)`
- Rename: `src/main/kotlin/app/mqttdiscover/profiles/ProfileStore.kt` → `SettingsStore.kt`, class `ProfileStore` → `SettingsStore`, `AppGraph.profileStore` → `AppGraph.settingsStore`, `ProfileStoreTest` → `SettingsStoreTest`. `ProfileLoadResult` keeps its name.
- Modify: every use in `src/main` and `src/test`. Use the IDE rename (`rename_refactoring`) for the classes and properties, not text replacement.

**Interfaces:**
- Produces: `app.mqttdiscover.profiles.Settings` (same fields as before), `ProfileLoadResult.Loaded.settings`, `SettingsStore` (same members as `ProfileStore`) and `AppGraph.settingsStore`. Later tasks use these names: wherever they say `ProfileStore` or `graph.profileStore`, read `SettingsStore` and `graph.settingsStore`.

- [ ] **Step 1: Write the guard test** in `ProfileStoreTest` (it becomes `SettingsStoreTest` in Step 2): `a file written before the rename still loads`. Write a literal JSON string with `schemaVersion`, one profile, `theme` and `treeLayouts`, using the current format; `load()` gives `Loaded` with those values. It passes before the rename too: it proves the format did not change.
- [ ] **Step 2: Rename** the classes, files, properties and the test class.
- [ ] **Step 3: Check** `grep -rnE "ProfilesDocument|ProfileStore\b|profileStore" src` matches nothing, then run `./gradlew test`. Expected: PASS.
- [ ] **Step 4: Run** `./gradlew check`, then commit `refactor: rename ProfilesDocument to Settings and ProfileStore to SettingsStore`.

---

### Task 5: `SavedSettings` becomes the only writer of the settings file

**Files:**
- Move: `AppDocument` from `ui/App.kt` (lines 104–147) to `src/main/kotlin/app/mqttdiscover/profiles/SavedSettings.kt`, renamed `SavedSettings` (property `doc` → `settings`), together with `savedTreeLayout` and `keepTreeLayout`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/ThemeChoice.kt`: `chooseTheme` sets `Tokens.theme` and calls `settings.setTheme(theme.id)`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt`: the saved-settings part of `saveProfiles` goes into `SavedSettings.saveProfiles`; the UI function keeps deleting saved messages, `workspaces.updateProfiles` and `notifyWorkspaces`, and builds the notice from the result
- Modify: `src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceHost.kt`: `storeTabs` becomes `settings.rememberTabs(...)`; `NoWorkspace`'s broken-file banner calls `settings.startOver()`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt`: the broken-file banner calls `settings.startOver()`
- Modify: `src/main/kotlin/app/mqttdiscover/Main.kt`: `saveWindow` becomes `settings.saveOnClose(WindowSettings(...))`; construct with `SavedSettings(graph.settingsStore)`
- Test: `src/test/kotlin/app/mqttdiscover/profiles/SavedSettingsTest.kt`. Update the constructor calls in `ThemeChoiceTest`, `ProfilesEditingTest`, `TreeColumnsStateTest`, `WorkspaceHostUiTest`, `TourInAppUiTest` and `SettingsMenuUiTest`

**Interfaces:**
- Produces, in `app.mqttdiscover.profiles`:

```kotlin
class SavedSettings(private val store: SettingsStore) {        // loads store.load() in the constructor
    var loadResult: ProfileLoadResult      // Compose state, private set
    var settings: Settings                 // Compose state, private set
    val writable: Boolean
    val file: Path                         // store.file
    fun setTheme(id: String)                                       // memory; written now if writable, IOException logged
    fun saveProfiles(profiles: List<EnvironmentProfile>, activeId: String?): ProfilesSave
    fun savedTreeLayout(profileId: String): TreeLayout?
    fun keepTreeLayout(profileId: String, layout: TreeLayout?)     // memory; written by saveOnClose
    fun rememberTabs(workspaces: List<WorkspaceDescriptor>, selected: WorkspaceId?, activeProfileId: String?) // memory; drops TourSample.PROFILE_ID
    fun saveOnClose(window: WindowSettings)                        // writes settings + window if writable; IOException logged, not thrown
    @Throws(IOException::class) fun startOver()                    // quarantine the broken file; empty settings that keep the theme
}
sealed interface ProfilesSave {
    data object Saved : ProfilesSave
    data object Refused : ProfilesSave                 // Unsupported file: nothing written
    data class Failed(val message: String?) : ProfilesSave
}
```

`saveProfiles` does what the saved-settings half of `ui.saveProfiles` does now: pick the selected profile, prune `treeLayouts` to the profiles that are kept, quarantine first when not writable, then save and update `settings`. `rememberTabs` filters out the tour workspace itself, so no caller can forget to.

- [ ] **Step 1: Write the failing tests** in `SavedSettingsTest`, against `SettingsStore(dir.resolve("profiles.json"))`:
  - `a theme is written at once when the file is writable`.
  - `theme, window and tabs never write over a broken or newer file`: for `"{ broken"` and `"""{"schemaVersion": 99}"""`, call `setTheme`, `rememberTabs` and `saveOnClose`; the file content is unchanged.
  - `saving profiles over a broken file quarantines it first`: the result is `Saved`, a quarantined copy exists, and the new file loads as `Loaded`.
  - `saving profiles over a newer file is refused`: the result is `Refused` and the file is unchanged.
  - `saving profiles drops tree layouts of removed profiles` (moved from `ProfilesEditingTest`).
  - `tabs and tree layouts are written with the window on close`.
  - `the tour workspace is never remembered`.
  - `start over keeps the theme and leaves empty settings`.
  - `a failing write is reported, not thrown`: make the write fail with a directory at `profiles.json.tmp` (as in `ThemeChoiceTest`); `saveProfiles` returns `Failed`, and `saveOnClose` returns normally.
- [ ] **Step 2: Run** `./gradlew test --tests "app.mqttdiscover.profiles.SavedSettingsTest"`. Expected: compilation fails, because `app.mqttdiscover.profiles.SavedSettings` doesn't exist.
- [ ] **Step 3: Implement `SavedSettings` and switch every writer listed under Files.** Afterwards, `grep -rn "settingsStore.save\|quarantineBrokenFile" src/main/kotlin` matches only `profiles/SavedSettings.kt` and `SettingsStore.kt`.
- [ ] **Step 4: Run** `./gradlew test`. Expected: PASS.
- [ ] **Step 5: Run** `./gradlew check`, then commit `refactor: SavedSettings owns every write of the settings file`.

---

### Task 6: `AppGraph` owns the saved settings, and profile names come from it

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/AppGraph.kt`: remove `@Volatile var profileNames`; add `val settings: SavedSettings by lazy { SavedSettings(settingsStore) }`
- Modify: `src/main/kotlin/app/mqttdiscover/profiles/SavedSettings.kt`: add `fun profileName(id: String): String?`, backed by a `@Volatile` map that is updated wherever `settings` changes
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt` (lines 55, 68, 80) and `WorkspaceUiState.kt` (line 80): `app.profileNames[id]` becomes `app.settings.profileName(id)`
- Modify: `Main.kt:56–58`, `ui/App.kt:285`, `ui/ProfilesEditing.kt:84`, `ui/workspace/WorkspaceHost.kt:105`: delete the `profileNames` assignments. `Main` uses `graph.settings`
- Modify: remove the `document` parameter from `WorkspaceHost`, `App`, `ProfilesDialogWindow` and `NoWorkspace`; they read `graph.settings`. `treeColumnsControl` takes the name from `settings.profileName`
- Test: `SavedSettingsTest`, plus `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt`; update the UI tests that pass `document`

**Interfaces:**
- Consumes: `SavedSettings` (Task 5).
- Produces: `AppGraph.settings: SavedSettings` and `SavedSettings.profileName(id: String): String?`. The old `profileNames` mutable map no longer exists.

- [ ] **Step 1: Write the failing tests:**
  - In `SavedSettingsTest`, `profile names follow the saved settings`: after loading, `profileName("a") == "A"`; after `saveProfiles` with `a` renamed to `"A2"`, it returns `"A2"`; after `a` is removed, it returns `null`.
  - In `WorkspaceRuntimeTest`, `a renamed profile is known at once without composition`: seed the store with profile `a`/`"A"`, create the workspace, rename through `graph.settings.saveProfiles(...)`, then `workspace.ui.savedMessages`' profile lookup, or `graph.settings.profileName("a")` read from `Dispatchers.IO`, returns `"A2"`.
- [ ] **Step 2: Run** `./gradlew test --tests "app.mqttdiscover.profiles.SavedSettingsTest" --tests "app.mqttdiscover.workspace.WorkspaceRuntimeTest"`. Expected: compilation fails, because `profileName` and `AppGraph.settings` don't exist.
- [ ] **Step 3: Implement it and remove the assignments and parameters.** Afterwards, `grep -rn "profileNames" src/main/kotlin` matches nothing.
- [ ] **Step 4: Run** `./gradlew test`. Expected: PASS.
- [ ] **Step 5: Run** `./gradlew check`, then commit `refactor: AppGraph owns the saved settings; names derive from it`.

---

### Task 7: Record the decision and close out

**Files:**
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`: add D51 to §6; mark the backlog item "Architecture review 1–3" done
- Wiki: refresh `openwiki/` locally with the `openwiki` skill (never by hand, never through a workflow)

- [ ] **Step 1: Add D51:** "Workspace seams (architecture review 2026-12-25): view commands go through `WorkspaceView`, which pairs each with a refresh; the inspected topic's search, mode, folds and jobs live in `InspectController`, which App follows while composed; `SavedSettings` (package `profiles`, Compose snapshot state) is the only writer of the settings file and the source of profile names, owned by `AppGraph`. No visible change." Status `Decided 2026-12-25 (user)`, link to this plan.
- [ ] **Step 2: Run** the full suites: `./gradlew check`, then `./gradlew integrationTest` (Docker; workspace wiring changed). Count the results from `build/test-results/test/*.xml` and `build/test-results/integrationTest/*.xml`, and quote any failure in full.
- [ ] **Step 3: Refresh the wiki** with the `openwiki` skill (`openwiki_begin` … `openwiki_finish`).
- [ ] **Step 4: Commit** `docs: record D51 workspace seams`, including the wiki changes.
- [ ] **Step 5: Leave the manual checks to the user.** List them: switch tabs while a payload is shown, Changes mode with a base, the theme with a broken settings file, closing the window. GUI checks are the user's job.
