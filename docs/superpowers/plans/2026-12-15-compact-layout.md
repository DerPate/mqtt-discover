# Compact Layout (D44) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make MQTT Discover usable on a 1366×768 laptop (≈1366×700 dp content) down to a 960×600 dp window, with every number shown whole or not at all and every hidden thing named.

**Architecture:** Each region measures itself with `BoxWithConstraints` and picks a tier from pure, unit-tested functions (`TreeColumns.visibleFor`, `StatusFit.hidden`, `gutterChars`, …). Fold and expand choices live in `WorkspaceUiState` (per workspace, never in the profile document). One shared `Tooltip` wrapper (`TooltipArea`) keeps the full value of anything shortened.

**Tech Stack:** Kotlin, Compose Desktop (foundation `TooltipArea`, `SubcomposeLayout`, `Popup`), Compose UI tests (`runComposeUiTest`).

**Spec:** `docs/superpowers/specs/2026-12-15-compact-layout-design.md` (D44), mockup `mockup/layout-mockup.html` ("Window:" selector), spec §14 line on D44.

## Global Constraints

- Target 1366×700 dp content; minimum window 960×600 dp (`MIN_WINDOW_SIZE`). Saved sizes and dialogs are clamped to the screen's usable area.
- Thresholds in dp, measured on the region itself, never on the window — except the metadata default, which uses the app content height (< 760 dp).
- No number, time, size or count is clipped or ellipsized. Only free text (topic paths, host names, payload previews, notices) may end in "…", and then its full value is reachable (tooltip, selectable field or Copy).
- A warning (ingress loss > 0, evictions/drops shown as warn, notices, amber unencrypted state) is never hidden to save space.
- No new data, no new actions, no "small screen mode" switch. `WindowSettings` schema unchanged.
- Payload rows stay painted by `PaintedRowText`; the gutter change only touches its width.
- Copy (exact strings): `Hidden: Payload · Topics · Messages` (only the hidden ones, in that order); rail labels `Topics` and `History · N`; `More ▾`; `Details ▾` / `Less ▴`; `+N more`; row tooltip `<path> · <n> topics · <n> messages · last <age> ago` (topics part only when > 0); fold buttons ◀ / ▶.
- Test-first; `./gradlew check` before every commit; one commit per task.

## Review Focus

- A topic tree pane exactly at a threshold (560 / 420 / 350 dp): the column is visible at the threshold and hidden 1 dp below. Pinned in Task 3 tests.
- Status strip with a warning segment of the highest hide rank (Evicted shown as warn) at 960 dp: it must stay while calmer, lower-rank counters go. Pinned in Task 7.
- Release update hint plus a long logging-warning notice at 1366 dp: the hint stays whole (`v` + full version), the notice ellipsizes. Pinned in Task 7.
- History auto-fold: the user unfolds history in a narrow pane, then the pane width changes; the user's choice must win. Pinned in Task 5.
- Payload gutter with a 25 MB byte-offset view (8+ digit offsets with grouping commas): gutter wide enough for the last offset, never clipped. Pinned in Task 6.

---

### Task 1: Minimum window size, dialog clamping, shared tooltip

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/WindowPlacement.kt`, `src/main/kotlin/app/mqttdiscover/Main.kt`, `src/main/kotlin/app/mqttdiscover/ui/App.kt`, `src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt`, every other `rememberDialogState(size = …)` call, `src/main/kotlin/app/mqttdiscover/ui/Controls.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/WindowPlacementTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/TooltipUiTest.kt`

**Interfaces:**
- Produces: `val MIN_WINDOW_SIZE = DpSize(960.dp, 600.dp)`; `fun dialogSize(wanted: DpSize, screen: DpSize = primaryScreenArea()): DpSize`; `@Composable fun Tooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit)` in `Controls.kt`.

- [ ] Write tests: `dialogSize(DpSize(900.dp, 760.dp), DpSize(1366.dp, 728.dp)) == DpSize(900.dp, 728.dp)`; a dialog that fits is kept; `initialWindowSize(DpSize(400.dp, 300.dp), fullHdAt125) == MIN_WINDOW_SIZE` (a saved size below the minimum is raised); a screen smaller than the minimum still wins (`initialWindowSize(null, DpSize(900.dp, 560.dp)) == DpSize(900.dp, 560.dp)`). Tooltip test: hovering the wrapped content for longer than the delay shows the tooltip text (`performMouseInput { moveTo(center) }`, `mainClock.advanceTimeBy(1000)`, `onNodeWithText(text).assertExists()`).
- [ ] Run, watch them fail (unresolved references).
- [ ] Implement: `initialWindowSize` clamps to `[MIN_WINDOW_SIZE, screen]` with the screen winning; `Main.kt` sets `window.minimumSize = Dimension(960, 600)` in the window's `LaunchedEffect` (AWT user-space units equal dp, see `primaryScreenArea`); wrap every dialog size in `dialogSize(...)`; `Tooltip` wraps `TooltipArea` (delay 500 ms, panel background, line border, hint size UI font).
- [ ] Run `./gradlew test --tests '*WindowPlacementTest' --tests '*TooltipUiTest'`, then `./gradlew check`; commit `feat(ui): minimum window size, dialogs fit the screen and a shared tooltip (D44)`.

### Task 2: Top bar below 1440 dp

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/connection/ConnectionBar.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/connection/ConnectionBarUiTest.kt`, `ConnectionLabelsTest.kt`

**Interfaces:**
- Consumes: `Tooltip` (Task 1).
- Produces: `fun securityShortLabel(p: EnvironmentProfile): String` → `"No TLS" | "TLS" | "mTLS"`; `internal val TOP_BAR_COMPACT_BELOW = 1440.dp`.

- [ ] Tests: `securityShortLabel` for the three modes; at bar width 1366 dp (`Box(Modifier.width(1366.dp))`) there is no "MQTT Discover" text node, the chip text is `mTLS`, Connect, Edit profiles… and the ⓘ button exist; at 1500 dp the brand and the full security label (`mTLS · client.p12`) are shown.
- [ ] Watch them fail.
- [ ] Implement with `BoxWithConstraints`; compact: no brand, address `maxLines = 1, overflow = Ellipsis` inside `Tooltip(address)`, chip shows the short label inside `Tooltip(full label)`. The state label keeps `weight(1f)`; buttons never shrink.
- [ ] Tests green, `./gradlew check`, commit `feat(ui): compact top bar below 1440 dp (D44)`.

### Task 3: Tree column tiers, hidden-columns line, row tooltip

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/tree/TreeRow.kt`, `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/tree/TreeColumnsTest.kt`, `TreePaneUiTest.kt`

**Interfaces:**
- Produces: `internal data class VisibleColumns(val preview: Boolean, val topics: Boolean, val messages: Boolean) { val hiddenLabel: String? }` and `TreeColumns.visibleFor(paneWidth: Dp): VisibleColumns` (preview ≥ 560, topics ≥ 420, messages ≥ 350); `fun rowTooltip(row: RowSummary, ageNanos: Long): String`. `TreeRow(..., columns: VisibleColumns = VisibleColumns.ALL, ...)`.

- [ ] Unit tests: `visibleFor(560.dp).preview == true`, `visibleFor(559.dp)` hides only preview with `hiddenLabel == "Hidden: Payload"`; `419.dp` → `"Hidden: Payload · Topics"`; `349.dp` → `"Hidden: Payload · Topics · Messages"`; `560.dp` → `hiddenLabel == null`. `rowTooltip` for a branch with 12 topics, 340 messages, age 3 s → `"a/b · 12 topics · 340 messages · last 3 s ago"` (use `AgeFormat.format` for the age, `grouped()` for counts); a leaf with 0 topics omits the topics part.
- [ ] UI tests: `TreePane` in a 400-dp box has no `preview:` / `topics:` nodes, `messages:` and the Last column exist, `Hidden: Payload · Topics` is shown, and the `1,234 topics · 56,789 messages` summary is shown next to the search (still exactly once); at 700 dp all columns, no "Hidden:" text.
- [ ] Watch them fail.
- [ ] Implement: `TreePane` body in `BoxWithConstraints`, compute `VisibleColumns` once, pass it to `ColumnHeader` and `TreeRow`; skip hidden cells (no zero-width cells). When `!columns.preview`, the header summary moves into the search row before the hidden label. Wrap each row in `Tooltip(rowTooltip(row, nowNanos - row.lastActivityNanos))`.
- [ ] Tests green, `./gradlew check`, commit `feat(tree): drop columns by pane width and name what is hidden (D44)`.

### Task 4: Tree fold to a rail

**Files:**
- Modify: `TreePane.kt`, `src/main/kotlin/app/mqttdiscover/ui/AppWindow.kt`, `src/main/kotlin/app/mqttdiscover/ui/App.kt`, `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceUiState.kt`
- Create: `src/main/kotlin/app/mqttdiscover/ui/Rail.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/AppWindowTest.kt`, `TreePaneUiTest.kt`

**Interfaces:**
- Produces: `@Composable fun Rail(label: String, tag: String, contentDescription: String, onUnfold: () -> Unit)` (26 dp wide, ▶ above the label rotated 90°, whole rail clickable); `WorkspaceUiState.treeFolded: Boolean` (mutable state, default false); `AppWindowContent(..., treeFolded: Boolean = false, onUnfoldTree: () -> Unit = {})`; `TreePane(..., onFold: (() -> Unit)? = null)` (◀ button tagged `tree:fold`, description "Hide topic tree").

- [ ] Tests: clicking `tree:fold` calls `onFold`; `AppWindowContent(treeFolded = true)` does not compose `left`, shows a `tree:rail` node 26 dp wide containing "Topics", and clicking it calls `onUnfoldTree`; the splitter is absent while folded.
- [ ] Watch them fail.
- [ ] Implement; `App.kt` wires `ui.treeFolded`. Selection and expansion live in the state owner and are untouched by folding.
- [ ] Tests green, `./gradlew check`, commit `feat(tree): fold the topic tree to a rail (D44)`.

### Task 5: Narrow Inspect — More ▾, two-line history, history fold

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/inspect/InspectPane.kt`, `HistoryColumn.kt`, `WorkspaceUiState.kt`, `App.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/inspect/InspectPaneUiTest.kt`, `InspectLayoutTest.kt`

**Interfaces:**
- Consumes: `Rail` (Task 4).
- Produces: `internal const val INSPECT_COMPACT_BELOW_DP = 760`, `HISTORY_FOLD_BELOW_DP = 560`; `internal fun historyFolded(choice: Boolean?, paneWidth: Dp): Boolean = choice ?: (paneWidth < 560.dp)`; `WorkspaceUiState.historyFolded: Boolean?` (null = automatic); `InspectPane(..., historyFolded: Boolean? = null, onHistoryFold: (Boolean) -> Unit = {})`; `HistoryColumn(..., compact: Boolean = false, onFold: (() -> Unit)? = null)`.

- [ ] Unit test `historyFolded`: `(null, 559.dp) == true`, `(null, 560.dp) == false`, `(false, 400.dp) == false`, `(true, 900.dp) == true`.
- [ ] UI tests at 700 dp: "Clear retained message…", "Export…", "Save original payload…" are not shown; `More ▾` opens a menu with all three, and each calls its action; the history column is 124 dp wide and an entry shows time and size on two lines (the size node sits below the time node). At 900 dp the three buttons are inline and there is no `More ▾`. At 500 dp with `historyFolded = null` the `history:rail` with `History · 3` is shown and clicking it calls `onHistoryFold(false)`; with `historyFolded = false` at 500 dp the list is shown.
- [ ] Watch them fail.
- [ ] Implement with `BoxWithConstraints` around the Inspect column; `More ▾` is a `DropdownMenu` anchored to a `ToolButton`. History header gets a ◀ (`history:fold`, "Hide history") calling `onFold`. `App.kt` wires `ui.historyFolded`.
- [ ] Tests green, `./gradlew check`, commit `feat(inspect): More menu, narrow history and history fold in a narrow Inspect (D44)`.

### Task 6: Metadata one-liner and digit-fitted gutter

**Files:**
- Modify: `MetadataGrid.kt`, `InspectPane.kt`, `AppWindow.kt`, `WorkspaceUiState.kt`, `App.kt`, `PayloadViewer.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/inspect/MetadataSummaryTest.kt`, `InspectPaneUiTest.kt`, `src/test/kotlin/app/mqttdiscover/ui/inspect/GutterWidthTest.kt`

**Interfaces:**
- Produces: `val LocalAppContentHeight = compositionLocalOf { Dp.Unspecified }` (provided by `AppWindowContent` from its root height); `internal fun metadataOpen(choice: Boolean?, appHeight: Dp): Boolean = choice ?: !(appHeight < 760.dp)`; `fun propertiesSummary(r: MessageRecord, version: MqttVersion): String` → `"MQTT 3.1.1: no properties"` | `"Properties not retained"` | `"2 properties · 1 user property"`; `WorkspaceUiState.metadataOpen: Boolean?`; `InspectPane(..., metadataOpen: Boolean? = null, onMetadataOpen: (Boolean) -> Unit = {})`; `internal fun gutterChars(first: String, last: String): Int = maxOf(3, first.length, last.length)`.

- [ ] Unit tests: `propertiesSummary` for 3.1.1, NOT_RETAINED, and a V5 record with content type + response topic set and one user property → `"2 properties · 1 user property"`; singular/plural for 1 / 0. `metadataOpen(null, 700.dp) == false`, `(null, 760.dp) == true`, user choice wins. `gutterChars("1", "42") == 3`, `gutterChars("0", "26,214,384") == 10`.
- [ ] UI tests: with `LocalAppContentHeight provides 700.dp` the summary line shows time, `1,234 bytes`, `QoS 1`, `Retained` and `Details ▾`; clicking it calls `onMetadataOpen(true)`; the open grid shows `Less ▴`. A 3-line payload's `gutter` node is narrower than 92 dp; a byte-offset view whose last row starts at 26,214,384 has a gutter at least as wide as that label's measured text.
- [ ] Watch them fail.
- [ ] Implement: summary row (FlowRow, wraps rather than clips) with `Details ▾` at the end; `Less ▴` at the top right of the grid. Gutter width = `gutterChars × width of "0"` (one `rememberTextMeasurer` measure in `Tokens.monoFont`/`monoSize`) + 16 dp, computed once per view from the first and last row labels; applies to `PayloadRows` and `EncodedPayloadViewer`.
- [ ] Tests green (including `RowPainterTest`), `./gradlew check`, commit `feat(inspect): one-line metadata on short windows and a gutter that fits its digits (D44)`.

### Task 7: Status strip ranking, +N more, update hint whole

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/status/StatusStrip.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/status/StatusFitTest.kt`, `StatusStripUiTest.kt`

**Interfaces:**
- Produces: `StatusSegment(text, warn, rank: Int? = null)` — `null` never hides (rate, ingress loss, notices, every warn segment); ranks: App memory 2, Display lag 3, History 4, Processed 5, Ingress queue 6, Evicted 7, Update interval 8 (hidden first). `object StatusFit { fun hidden(widths: List<Int>, ranks: List<Int?>, fixedWidth: Int, available: Int, gap: Int, moreWidth: (Int) -> Int): Set<Int> }` — hides by descending rank, skipping warn/unranked, until the shown segments + fixed parts + the `+N more` button fit.
- [ ] Unit tests for `StatusFit.hidden`: everything fits → empty set; one too many → hides the rank-8 index; an unranked segment is never hidden, so rank 6 goes after rank 8 when rank 7 is unranked. `StatusSegments.of`: Evicted is `warn = true, rank = null` when evicted > 0 (mockup: `warn: S.evicted > 0`; design anti-goal names evictions as a warning) and `rank = 7` when 0; every `warn` segment has `rank == null`; rate and ingress loss have `rank == null`.
- [ ] UI tests: at 1366 dp with `updateNotice = ReleaseNotice("1.4.0", …)` the node `Update available · v1.4.0` is displayed and its text layout has no ellipsis (`hasVisualOverflow == false`), `+N more` exists; at 960 dp with `ingressLoss = 1_204` `Ingress loss 1,204` and `msg/s` are shown and `Update every 250 ms` is not; clicking `+N more` (tag `status:more`) opens a popup listing all counters (every `StatusSegments.of` text exists, including hidden ones); at 2400 dp there is no `+N more`.
- [ ] Watch them fail.
- [ ] Implement with `SubcomposeLayout`: export, batch and update hint are fixed (measured whole, placed in their current order), counters are measured unconstrained, `StatusFit.hidden` picks which to skip, the `+N more` button is subcomposed with the count and placed at the right end; notices keep the existing "take what is left" ellipsis. The activity dot stays visible even when "Update every" is hidden. The popover is a `Popup` above the button listing `segments` (live, recomposed with the strip), dismissed on outside click.
- [ ] Tests green (existing `StatusStripUiTest`/`OverloadUiTest` too), `./gradlew check`, commit `feat(status): counters give way by rank behind +N more; the update hint stays whole (D44)`.

### Task 8: Docs and full verification

**Files:**
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` (D44 status "Implemented 2026-12-15", status board), spec §14 only if wording changed.

- [ ] `./gradlew check` and the full `./gradlew test`; count results from `build/test-results/test/*.xml`; rerun the timing-sensitive `UiBridgeTest` if it fails.
- [ ] Note for the user: the GUI check at 1366×768 and on Windows is theirs.
- [ ] Commit `docs: D44 compact layout implemented`.
