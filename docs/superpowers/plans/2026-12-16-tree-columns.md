# Tree columns (D47) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the user drag the Topic column width, switch tree columns on and off from a Columns ▾ menu, and optionally keep that layout per profile across restarts.

**Architecture:** A pure layout function turns pane width, count widths and the user's `TreeLayout` into a `ColumnLayout` that header and rows share. `TreeLayout` lives in `WorkspaceUiState` for the session; when "Keep" is ticked it is mirrored into `ProfilesDocument.treeLayouts[profileId]`, which is written on app close with the window size.

**Tech Stack:** Kotlin, Compose Desktop (Material 3, `Popup`), Jackson (profiles document), kotlin.test + Compose UI tests (`runComposeUiTest`).

**Spec:** `docs/superpowers/specs/2026-12-16-tree-columns-design.md` (D47), mockup `mockup/layout-mockup.html` (`layoutCols`, `openColsMenu`).

## Global Constraints

- Topic width set by drag: at least 100 dp; it can't push Messages or Last out (the preview and Topics give way first). Double-click on the grip: automatic.
- Fit rule: Topic and Last stay unless switched off; Payload, then Topics, then Messages are hidden when they don't fit next to the Topic column (set width, or 170 dp when automatic); the preview needs at least 120 dp. Gap 10 dp, row padding 10 dp each side.
- Automatic widths: Topic : preview = 1.1 : 1.5; Topic alone fills when the preview is hidden. Set width: preview takes the rest (weight 1); no preview leaves the space empty.
- Hidden line: "Hidden: " + names in order Payload, Topics, Messages, Last joined by " · "; switched-off ones end in " (off)". Clicking it opens the menu.
- Menu copy: "Topic" (ticked, disabled), "Topics", "Messages", "Last", "Payload preview", "Automatic Topic width", "Keep this layout after restart"; hint "Off: every start begins with all columns and automatic width." or "Columns and Topic width are saved with the profile <name>."
- Button copy: "Columns ▾". Grip tooltip: "Drag to set the Topic width · double-click for automatic".
- Persistence: `ProfilesDocument.treeLayouts: Map<String, TreeLayout>? = null`, no schema bump; deleting a profile drops its entry. Not in `EnvironmentProfile`.
- `./gradlew check` passes before each commit; one commit per task, conventional prefixes, mention D47.

## Review Focus

- A Topic width saved on a wide screen, restored into a narrow pane: Topic must not push Messages/Last out; it is capped at layout time, not only while dragging (test in Task 1).
- Every optional column switched off: the row is Topic only, the hidden line lists all four with "(off)" (Task 1).
- Count columns wider than default (large totals) move the fit limits; nothing numeric is clipped (Task 1, with `CountWidths` input).
- Unticking "Keep" removes the profile's saved entry, so the next start is fresh (Task 4).
- A saved layout for a profile that is then deleted doesn't linger in the document (Task 2).

---

### Task 1: Column layout model

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/profiles/TreeLayout.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/tree/TreeRow.kt` (`TreeColumns`, `VisibleColumns`, row cells)
- Modify: `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt` (`ColumnHeader`, `TopicSearch` take the new layout)
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/TreeColumnsTest.kt`, adjust `TreePaneUiTest` width cases

**Interfaces:**
- Produces:
  - `enum class TreeColumn { PREVIEW, TOPICS, MESSAGES, LAST }` (declaration order = hidden-line order) and `data class TreeLayout(val off: Set<TreeColumn> = emptySet(), val topicWidthDp: Int? = null)` in `app.mqttdiscover.profiles` (Jackson-friendly, plain values).
  - `VisibleColumns(preview, topics, messages, last: Boolean = true, off: Set<TreeColumn> = emptySet())`; `hiddenLabel` per Global Constraints.
  - `data class ColumnLayout(val visible: VisibleColumns, val topicWidth: Dp?)` — `topicWidth` null = automatic weights.
  - `TreeColumns.layout(paneWidth: Dp, counts: CountWidths, layout: TreeLayout): ColumnLayout` replaces `visibleFor`. Constants: `minTopic = 170.dp` (automatic minimum), `minTopicSet = 100.dp`, `minPreview = 120.dp`.
  - `TreeColumns.maxTopicWidth(paneWidth: Dp, counts: CountWidths, layout: TreeLayout): Dp` = inner width minus visible Messages and Last (with gaps); used by the drag and by `layout` to cap a restored width.

- [ ] **Step 1: Replace the threshold test with fit-rule tests** in `TreeColumnsTest`:
  - automatic, default counts: `layout(552.dp, CountWidths(), TreeLayout()).visible == VisibleColumns.ALL`; at `551.dp` preview hidden, label "Hidden: Payload"; at `411.dp` "Hidden: Payload · Topics"; at `325.dp` "Hidden: Payload · Topics · Messages" (pane − 20 dp padding vs 170 + 58+10 + 76+10 + 58+10 [+120+10]).
  - set width 120: `layout(540.dp, CountWidths(), TreeLayout(topicWidthDp = 120))` shows all and `topicWidth == 120.dp`.
  - off: `TreeLayout(off = setOf(TOPICS, LAST))` at 540 dp → label "Hidden: Topics (off) · Last (off)", preview shown.
  - all off: label "Hidden: Payload (off) · Topics (off) · Messages (off) · Last (off)".
  - wide counts: `CountWidths(topics = 90.dp, messages = 110.dp)` at 552 dp hides the preview.
  - restored too wide: `TreeLayout(topicWidthDp = 900)` at 400 dp → Messages and Last visible, `topicWidth == maxTopicWidth(...)`.
- [ ] **Step 2: Run** `./gradlew test --tests '*TreeColumnsTest*' -q` — expected: compile failure (`layout` undefined).
- [ ] **Step 3: Implement** `TreeLayout`, `TreeColumn`, `ColumnLayout`, `layout`, `maxTopicWidth`; drop order PREVIEW, TOPICS, MESSAGES as in the mockup's `layoutCols`. Rows and header: `TopicCell` uses `Modifier.width(topicWidth)` when set, else today's weight + `widthIn(min = 170.dp)`; `Last` cell and header only when `visible.last`; preview weight `PREVIEW_WEIGHT` when automatic, `1f` when set. `TreePane` gets a `layout: TreeLayout = TreeLayout()` parameter for now and computes `TreeColumns.layout(maxWidth, counts, layout)`.
- [ ] **Step 4: Run** `./gradlew test --tests '*TreeColumnsTest*' --tests '*TreePaneUiTest*' -q`; fix `TreePaneUiTest` cases that assumed 560/420/350 to the new limits. Expected: PASS.
- [ ] **Step 5: Commit** `feat(tree): columns follow the Topic width and switched-off columns (D47)`.

### Task 2: Persist layouts in the profiles document

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/profiles/ProfilesDocument.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt` (`saveProfiles`)
- Test: `src/test/kotlin/app/mqttdiscover/profiles/ProfileStoreTest.kt`, the existing `saveProfiles` test file (find with `grep -rl saveProfiles src/test`)

**Interfaces:**
- Consumes: `TreeLayout`, `TreeColumn` (Task 1).
- Produces: `ProfilesDocument.treeLayouts: Map<String, TreeLayout>? = null`.

- [ ] **Step 1: Tests:** `tree layouts round-trip and an older document reads none` — save a document with `treeLayouts = mapOf("p1" to TreeLayout(setOf(TreeColumn.LAST), 150))`, load, assert equal; a JSON without the field loads `treeLayouts == null` with `schemaVersion == 3`. And `deleting a profile drops its saved tree layout` — `saveProfiles` with p1 removed leaves `doc.treeLayouts` without "p1".
- [ ] **Step 2: Run** the two tests — expected: compile failure.
- [ ] **Step 3: Implement** the field; in `saveProfiles` build `next` with `treeLayouts = doc.treeLayouts?.filterKeys { id -> profiles.any { it.id == id } }?.takeIf { it.isNotEmpty() }`.
- [ ] **Step 4: Run** `./gradlew test --tests '*ProfileStoreTest*' --tests '<saveProfiles test class>' -q` — PASS.
- [ ] **Step 5: Commit** `feat(profiles): keep tree column layouts per profile in the document (D47)`.

### Task 3: Grip, Columns ▾ menu and hidden link

**Files:**
- Create: `src/main/kotlin/app/mqttdiscover/ui/tree/ColumnsMenu.kt` (menu popup and its entries)
- Modify: `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt` (grip in `ColumnHeader`, button and link in `TopicSearch`, right-click on header)
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/TreePaneUiTest.kt`

**Interfaces:**
- Consumes: Task 1 types, `AppCheckbox`, `Tooltip`.
- Produces: `TreePane(..., columns: TreeColumnsControl? = null)` with
  `class TreeColumnsControl(val layout: TreeLayout, val onLayoutChange: (TreeLayout) -> Unit, val keep: Boolean, val onKeepChange: (Boolean) -> Unit, val profileName: String)`; null keeps today's tree without button and grip (tour sample, tests). Test tags: `columns:button`, `columns:hidden`, `columns:grip`, `columns:menu`, `columns:box:<TOPICS|MESSAGES|LAST|PREVIEW>`, `columns:auto`, `columns:keep`.

- [ ] **Step 1: UI tests** in `TreePaneUiTest` (pane 545 dp wide, state held in a `mutableStateOf(TreeLayout())`):
  - `dragging the grip sets the Topic width and brings the preview back` — drag `columns:grip` left by 200 px; `layout.topicWidthDp` ≤ 200 and a `preview:` node exists.
  - `the grip stops at 100 dp` — drag left 1000 px → `topicWidthDp == 100`.
  - `double-clicking the grip returns to automatic width` → `topicWidthDp == null`.
  - `unticking Last hides the column and names it` — open via `columns:button`, click `columns:box:LAST`; text "Hidden: Payload · Last (off)" exists, menu still shown.
  - `the hidden line and a right-click on the header open the menu` — both show `columns:menu`.
  - `Automatic Topic width is disabled when automatic`; `the keep hint names the profile` ("Columns and Topic width are saved with the profile eu_prod." after ticking `columns:keep`, `onKeepChange(true)` called).
- [ ] **Step 2: Run** `./gradlew test --tests '*TreePaneUiTest*' -q` — expected: compile failure.
- [ ] **Step 3: Implement.** Grip: 6 dp box at the end of the Topic header cell, `pointerHoverIcon` E/W resize, `draggable` horizontally clamped to `[minTopicSet, maxTopicWidth]` starting from the cell's measured width, `combinedClickable(onDoubleClick)` (or pointer double-tap) clears the width, accent background on hover/drag, `Tooltip` text from Global Constraints. "Columns ▾" as a `ToolButton` at the end of the search row; the hidden label becomes a clickable hint with tag `columns:hidden`; the hidden line shows whenever `hiddenLabel != null` (also in a wide tree). Menu: the tree's popup style (`ContextMenu` look), entries per Global Constraints, ticking applies immediately and leaves it open; Escape and outside click close it.
- [ ] **Step 4: Run** `./gradlew test --tests '*TreePaneUiTest*' -q` — PASS.
- [ ] **Step 5: Commit** `feat(tree): drag the Topic width and choose columns from Columns ▾ (D47)`.

### Task 4: Session state, keep and restore

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceUiState.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/App.kt` (pass `TreeColumnsControl`; `AppDocument` helper)
- Test: `src/test/kotlin/app/mqttdiscover/ui/AppDocumentTreeLayoutTest.kt` (new)

**Interfaces:**
- Consumes: Tasks 1–3.
- Produces: `WorkspaceUiState.treeLayout: TreeLayout` and `keepTreeLayout: Boolean` (Compose state, seeded once); `fun AppDocument.keepTreeLayout(profileId: String, layout: TreeLayout?)` — non-null stores, null removes, in memory only (`doc = doc.copy(...)`); `fun AppDocument.savedTreeLayout(profileId: String): TreeLayout?`.

- [ ] **Step 1: Tests** `AppDocumentTreeLayoutTest`: `keeping stores the layout under the profile`, `unticking removes it and leaves other profiles`, `a stored layout seeds a new workspace with keep ticked` (helper `WorkspaceUiState`-free: assert `savedTreeLayout` drives the seed function `seedTreeLayout(ui, saved)` if introduced; otherwise test through `App` composition with a fake graph only if one already exists in tests — prefer the plain functions).
- [ ] **Step 2: Run** — compile failure.
- [ ] **Step 3: Implement.** In `App`, seed `ui.treeLayout`/`ui.keepTreeLayout` from `document.savedTreeLayout(workspace.profileId)` once per `WorkspaceUiState` (a `treeLayoutSeeded` flag on the state). `onLayoutChange` sets `ui.treeLayout` and, when keep, calls `keepTreeLayout(id, it)`; `onKeepChange(true)` stores the current layout, `false` stores null. Profile name from `graph.profileNames`. The tour's sample workspace passes `columns = null`. The existing close path (`saveWindow` writes `document.doc.copy(window = …)`) persists it; no new write.
- [ ] **Step 4: Run** `./gradlew check -q`, then count results in `build/test-results/test/*.xml` — all pass (rerun `UiBridgeTest` timing case once if it alone fails).
- [ ] **Step 5: Commit** `feat(tree): keep the column layout per profile when asked (D47)`; update the master plan status row/backlog entry to "implemented" in the same commit.
