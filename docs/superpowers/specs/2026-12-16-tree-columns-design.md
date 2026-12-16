# Tree columns: choose columns, drag the Topic width — design

Status: Decided 2026-12-16 (D47). The user asked for it, agreed to the approach and approved the mockup (`mockup/layout-mockup.html`, Columns ▾ and the grip on the Topic header).

## Intent

The Topic column takes all the width left over by the fixed columns. With short topic names that leaves a wide gap before the counts, and in a tree narrower than 560 dp the payload preview is hidden although the names would leave room for it. The user wants to drag the Topic column narrower, like the pane splitter, and to switch off columns they don't need, so the remaining columns (above all the payload preview) get the room.

## Goals

- A grip on the column header between "Topic" and the next column sets the Topic width. Double-click returns to automatic width (today's behaviour).
- A **Columns ▾** menu switches Topics, Messages, Last and the payload preview on or off. Topic can't be switched off.
- Every hidden column stays named (D44): "Hidden: Last (off) · Payload". Clicking that line opens the same menu.
- "Keep this layout after restart" in the menu, off by default. The user prefers a fresh start; others may want to keep it.

## Non-goals and anti-goals

- No reordering of columns and no width for the other columns: the count columns already fit their totals (D44).
- No general app settings page. The user wants one later; this feature doesn't wait for it (master plan backlog).
- Anti-goal: dragging Topic must never clip a number. Count columns are shown whole or hidden and named, as in D44.

## Approaches considered (for where the "keep" preference lives)

1. **A tick box in the Columns ▾ menu, saved per profile (chosen).** It sits where the layout is changed and needs no new screen. Per profile, because topic names differ by broker: eu_prod's long paths and devtest's short ones each keep their width.
2. A new Settings dialog. Rejected for now: a whole screen for one tick box. It becomes the right home once there are more app settings.
3. In Edit profiles. Rejected: that dialog holds connection settings only.

## Design (as agreed, see the mockup)

- **Grip.** An 8 dp wide handle on the right edge of the "Topic" header cell with a 1 dp line that is always visible (the column header's grey), so the edge reads as draggable; resize cursor; the line turns 2 dp accent while hovered or dragged (user feedback 2026-12-16: the hover-only handle was hard to see). Dragging sets the Topic width, at least 100 dp. It can't push Messages or Last out; the preview and Topics give way first. Double-click clears the width (automatic).
- **Which columns show.** Topic and Last stay unless switched off. Payload, then Topics, then Messages are hidden when they don't fit next to the Topic column: its set width, or 170 dp when automatic. The preview needs at least 120 dp. This replaces D44's fixed pane widths (560/420/350 dp) with the same rule measured on what is actually there; with automatic width the limits stay close to D44's (542/412/344 dp with the default count widths), and they follow wider count columns.
- **Widths.** Automatic: Topic and preview share the rest 1.1 : 1.5 as today, Topic alone takes it when the preview is hidden. Set: Topic has its width and the preview takes the rest; with no preview the space right of the last column stays empty, so counts sit next to short names.
- **Columns ▾.** A small button at the right end of the search line, and right-click anywhere on the column header. Menu: Topic (ticked, disabled), Topics, Messages, Last, Payload preview; then the Topic width as it is: "Topic width: 150 dp" with an **Automatic** button, or "Topic width: automatic · drag the line after Topic" with no button (user feedback 2026-12-16: a disabled menu entry didn't read as clickable); then **Keep this layout after restart** with a hint line: "Off: every start begins with all columns and automatic width." or "Columns and Topic width are saved with the profile <name>." Ticking a box applies at once and leaves the menu open.
- **Hidden line.** Lists auto-hidden columns plainly and switched-off ones with "(off)", in the order Payload, Topics, Messages, Last. It is a link that opens the menu. The row tooltip still shows every value (D44).
- **Keeping.** The layout lives in the workspace's UI state for the session. With "Keep" ticked, the profile's layout (switched-off columns and Topic width) is stored in the profiles document under that profile's id and a new workspace of that profile starts with it and with the box ticked. Unticking removes the entry. The document is written when the app closes, together with the window size.

- **Tour (added 2026-12-16).** An eighth stop, "Tree columns", after "Topic tree": it opens the Columns menu without taking focus (the tour keeps Esc and the arrow keys) and spotlights the search line, the column header and the menu together. Reveal's dim layer is a popup that sits above the menu, so the spotlight region is an invisible box over the union of both. The tour's sample workspace gets the controls but no Keep box (D45: nothing stored).

## Constraints

- Persistence: `ProfilesDocument` gains an optional `treeLayouts: Map<profileId, TreeLayout>`. Not part of `EnvironmentProfile`, so profile export and import don't carry it. No schema version bump: the field is optional and older versions ignore unknown fields (`FAIL_ON_UNKNOWN_PROPERTIES` is off); an older version saving the file drops it, which only loses the layout. Deleting a profile drops its entry.
- Thresholds stay measured on the tree pane itself (`BoxWithConstraints`), not the window.
- Payload rows of the Inspect viewer are untouched; the tree preview stays a single-line `Text`.

## Left to the builder

- The shape of the pure layout function (pane width, count widths, switched-off columns and Topic width in; visible columns, which ones were hidden for room, and column widths out) and its unit tests at the edges.
- The menu component (the tree's existing `Popup` menu style with `AppCheckbox`).
- Compose UI tests: drag and double-click on the grip, each tick box, the hidden line naming "(off)", the menu from the hidden line and from right-click, and keep/restore through the document.
