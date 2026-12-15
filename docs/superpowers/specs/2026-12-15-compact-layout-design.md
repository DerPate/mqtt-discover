# Compact layout for small screens — design

Status: Decided 2026-12-15 (D44). The user agreed to the approach, the design and the mockup.

## Intent

MQTT Discover should be usable on a 1366×768 laptop, not only on large or curved monitors. Every value on screen must still be correct there. Today some numbers are cut off without any sign: tree counts are squeezed, and status counters run past the edge of the strip. A cut-off `12,345` that reads as `12,34` is worse than a missing column.

## Goals

- **Target size:** the content area of a maximized 1366×768 window, about 1366×700 dp. This also covers 1920×1080 at 150 % scaling (1280×652 dp).
- **Minimum window size:** 960×600 dp. Below that the window can't be resized.
- **Shown whole or not at all.** No number, time, size or count is ever clipped or cut with an ellipsis. Only free text (topic paths, host names, payload previews) may end in an ellipsis, and its full value must stay reachable through a tooltip, a selectable field or Copy.
- **Nothing hidden without a sign.** Whenever something is hidden, the UI says so and shows how to get it back.

## Non-goals and anti-goals

- No separate "small screen mode" switch. The layout follows the space it actually has.
- No new data and no new actions. This feature only moves and hides what already exists.
- Anti-goal: a warning (ingress loss, evictions, the amber unencrypted state) is never hidden to save space.

## Approaches considered

1. **Adapt each region to its own width and height (chosen).** Each region reacts to its own size, and the regions keep their places. The behaviour is predictable and each region can be tested on its own.
2. **Stack the panes vertically below a breakpoint.** The current mockup does this below 900 px. Rejected: on a 700-dp-high screen it halves the tree and the payload, and both are what you're there to read.
3. **Scale the UI down (a zoom factor).** Rejected: text becomes too small to read on a laptop panel, and it fixes nothing on wide screens with a narrow pane.

## Design (as agreed, see `mockup/layout-mockup.html`, "Window:" selector)

- **Window.** The window has a minimum size of 960×600 dp. Saved sizes are still clamped to the screen. Dialogs are clamped to the screen's usable area too. The profiles dialog is currently 900×760 dp, which is taller than the 1366×768 work area.
- **Top bar.** Below 1440 dp of width, the brand text is dropped (the window title still says it), and the address ends in an ellipsis, with the full address in a tooltip. The address gives way before the connection state, which keeps its numbers (reconnect countdown); a longer state, such as an error, shows in full on hover. The security chip shows only its first part (`mTLS`, `TLS`, `No TLS`), with the full text in a tooltip. Connect/Disconnect, Edit profiles and ⓘ are always visible.
- **Topic tree.** Columns drop as the tree pane gets narrower: below 560 dp the payload preview goes, below 420 dp Topics, below 350 dp Messages. Topic and Last always stay. A line below the search names the hidden columns ("Hidden: Payload · Topics"). A row's tooltip shows its path, topic count, message count and age. When the header is narrow, the topics/messages summary moves below the search field instead of being cut off: in a narrow tree the field keeps its own line, and the match count, the summary and "Hidden: …" wrap on the line below it (review, 2026-12-15). The Topics and Messages columns are at least 58 and 76 dp and grow to fit the workspace totals, so a large count is never cut.
- **Folding the tree.** A ◀ button in the tree header folds the tree to a 26-dp rail labelled "Topics", and the rail unfolds it again. Selection and expansion are kept.
- **Inspect, below 760 dp of pane width.** Clear retained message…, Export… and Save original payload… move into a "More ▾" menu in the Inspect header. The history column narrows to 124 dp, with each entry on two lines: time, then size and R.
- **History fold.** History folds to a rail ("History · N") with ◀/▶. It starts folded when the pane is below 560 dp. The user's choice wins after that.
- **Metadata.** Below 760 dp of window height the metadata grid starts as one line: time, bytes, QoS, retained, and how many properties and user properties there are. "Details ▾" opens the full grid, and "Less ▴" closes it. The user's choice is kept for the workspace.
- **Payload gutter.** The gutter width follows the number of digits of the largest row number or byte offset, instead of a fixed 92 dp.
- **Status strip.** Counters are hidden in this order when they don't fit: update interval, Evicted, Ingress queue, Processed, History, Display lag, App memory. Rate and Ingress loss always stay. A counter in its warning state never goes. A "+N more" button at the right end opens a popover listing every counter live. A notice (such as "Logging is off: …") keeps a readable width of up to 280 dp before counters stop giving way; beyond that it ends in "…" and shows in full on hover and in the popover. Last resort, when even the parts that never go don't fit (several warnings at 960 dp): the export or batch result moves into the "+N more" popover (review, 2026-12-15). Batch and export segments keep their current place and width. The release update hint (D42) is not a counter: it keeps its place before the activity indicator and is shown whole, so counters go behind "+N more" first. This replaces D42's "first thing to shorten", which cut the label down to "Upda…" at 1366 dp and lost the version.

## Constraints

- Payload rows stay painted by `PaintedRowText`. The gutter change only touches its width.
- Thresholds are in dp and measured on the region itself (`BoxWithConstraints`), not on the window. A narrow tree on a wide screen behaves the same as on a laptop.
- Fold and expand states are UI state per workspace. They are not saved in the profile document. The `WindowSettings` schema doesn't change.

## Left to the builder

- How to pass hidden-column state to the header (shared `TreeColumns` layout tiers).
- Tooltip mechanics (`TooltipArea`) and the popover component for the status strip.
- Exact test seams. Compose UI tests at the threshold widths are expected for each rule above: tree tiers, More menu, history auto-fold, metadata default, status ranking with a warning segment, and the minimum window size.
