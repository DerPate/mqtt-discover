---
type: feature
title: JSON folding and wrap to width
description: How the Formatted view folds JSON objects and arrays (D49) from blocks recorded while formatting, how folds survive the next message, and how payload rows wrap at the pane width with sideways scrolling (D50), with the measured costs.
tags: [payload, viewer, json, folding, wrap, memory]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-91cbb74f96608b0aa0c87839
    resource: repo://docs/evidence/memory.md
  - id: openwiki-source-79de7004208d21a2a4e40ce3
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/JsonBlocks.kt
  - id: openwiki-source-56ad773bcada5e2889d8f051
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/JsonFolds.kt
  - id: openwiki-source-3fd91dec6424a340157511c0
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/JsonStreamFormatter.kt
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-ee6c4f2b21705885d2ae72e8
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/inspect/RowPan.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# JSON folding and wrap to width

Two viewer features added in December 2026 sit on top of the row index described in [Payload viewer, formatting and search](viewer-formatting-search.md):

- **D49, folding** (design `docs/superpowers/specs/2026-12-22-json-folding-design.md`): a fold column beside the Formatted view, a size label on folded blocks, Shift+click to fold or open a block with everything inside, and Collapse all / Expand all.
- **D50, wrap to width** (plan `docs/superpowers/plans/2026-12-22-wrap-to-width.md`): rows wrap at the pane width instead of a fixed 100 characters, and a row wider than the pane scrolls sideways, so nothing is cut off.

## Recording blocks while formatting

Folding needs to know where every object and array starts and ends. Instead of parsing the formatted text again, `JsonStreamFormatter.format` takes an optional `JsonBlocks.Recorder` and feeds it every token as it writes (D49 calls this the user's idea). The formatter starts a new line for every key, array item and closing bracket, so the recorder only counts lines:

- a `FIELD_NAME` or an array item is a child: it increments the parent's size and the line;
- a struct start records a block with its first line, parent and id;
- a struct end records the last line, or drops the block if it had no children (an empty `{ }` is written on one line, so there is nothing to fold).

The result is `JsonBlocks`: primitive arrays (first line, last line, size, parent, id, and a `BitSet` marking arrays), because a 16 MB text can hold hundreds of thousands of blocks. Their storage (`bytes`, 24 bytes per block plus the bitset) is held in the payload storage budget together with the formatted copy (`PayloadJobs`). If the JSON has more than 500,000 blocks (`MAX_BLOCKS`, about 12 MB of arrays), or the budget can't hold them, `build()` gives `null` and the text is shown without folding. Lookups are binary searches: `blockAtLine`, `firstAfter` and `enclosing(line)`, which walks parent links to list the blocks that would hide a line.

### Block ids: folds survive the next message

Each block gets a 64-bit id from its place in the JSON: the root is `1`, an object member hashes the parent id with the key's characters, an array item hashes the parent id with its index. The hash is FNV-1a's 64-bit prime (not `String.hashCode`, which would give `"Aa"` and `"BB"` the same id). Because ids depend only on the path, the same structure in the topic's next message has the same ids.

## Fold rules and visible rows

`JsonFolds` is an immutable map from block id to `Rule(folded, inside)`. `inside` says what blocks within this one do unless they have their own rule:

- a plain click sets `folded` on that block only;
- Shift+click (`inside = true`) removes the rules of every block within it and sets both `folded` and `inside`, so the block and everything inside follow;
- `COLLAPSED` (Collapse all) is a rule on the root that keeps the top level open and folds everything inside; Expand all is the empty `JsonFolds()`;
- `reveal(blocks, line)` opens every block enclosing a line, used when a search hit lies inside a fold (once per query, in `JsonFoldState`).

`FoldedRows.of(blocks, index, folds)` turns the rules into the rows the viewer shows. It walks the blocks once, keeping a stack of covering `inside` rules, and records only the outermost folded blocks: a folded block keeps the rows of its opening line, and the rows after them through its closing line are hidden. It stores, per visible fold, the last row of the opening line, its visible row and the first row after it, so `rowAt(visible)` and `visibleOf(row)` are binary searches and an unfolded text costs nothing. `widestFold` is the longest folded opening line, so the size label fits.

The fold state lives per inspected topic in the `InspectController`: search, view mode and folds reset when another topic is inspected and stay when the same topic shows its next message (see [Changes view and diff](../compare/changes-view-and-diff.md) for the controller). Folding is offered in the Formatted view only.

## Wrap to width

`RowWrap(paneColumns, minColumns)` describes the room in the pane. The Inspect pane measures it (`Modifier.measureRows` in `ui/inspect/RowPan.kt`): pane width minus 46 dp for the line-number gap, fold column and scrollbar, divided by the width of one row character. The minimum is 140 characters in a window wider than 1,080 dp and 40 in a smaller one. Until the pane is measured, the 100-column default from `RuntimeLimits` applies.

`RowWrap.columnsFor(src)` subtracts the line-number gutter, at least three characters (D44), wider when the line count (or, for one long line, the byte count) needs more digits. It counts from the text alone, so the result can't depend on an earlier wrap.

`PayloadJobs.wrap` reacts to a new `RowWrap`: the first one applies at once, later ones wait 150 ms (`REWRAP_AFTER_MS`) so a window drag doesn't rebuild for every pixel. The rewrap rebuilds only the row index on a worker, never the formatted copy, and drops the result if another message was shown meanwhile. It then restarts the search without scrolling again, and the viewer keeps the row that was at the top in place. A row still wider than the pane scrolls sideways (`RowPan`).

## Measured cost

From `docs/evidence/memory.md` (`viewerProbe`, shipped JVM settings):

| Run | Result |
| --- | --- |
| `formatted`, 14,667,390 bytes, 1,129,724 lines, 205,405 blocks, 10,000 frames | peak RSS 1,275 MB, 26 s |
| `folding`, same text, Collapse all / Expand all every 100 frames | peak RSS 1,345 MB, 31 s |
| Blocks of that text | 4,962,488 bytes, counted with the formatted copy |
| Rebuilding visible rows for Collapse all | 8 ms median, 42 ms first (on the UI thread) |
| Rewrapping a 25,000,000-byte single-line JSON at 10 widths | 167 ms first, 141 ms median (on a worker) |

Sideways scrolling did not change the `folding` peak (1,345 MB in both runs).

## Tests

`JsonBlocksTest` (recording, ids, empty blocks, the block limit), `JsonFoldsTest` (rules, `inside`, reveal, visible-row mapping), `JsonStreamFormatterTest`, `RowWrapTest`, `PayloadJobsTest` (rewrap), and the Compose UI tests `JsonFoldingUiTest` and `PayloadWrapUiTest`. `RowIndexTest` also gained cases found by mutation testing (see [Mutation testing](../testing/mutation-testing.md)).

## Related pages

- [Payload viewer, formatting and search](viewer-formatting-search.md)
- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
- [Shared resource budget](../workspaces/shared-resource-budget.md)
