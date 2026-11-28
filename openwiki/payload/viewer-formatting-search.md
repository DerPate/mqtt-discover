---
type: subsystem
title: Payload viewer, formatting and search
description: How the Inspect pane shows a payload raw or formatted — PayloadJobs on two workers, the streaming JSON formatter and its budget, the linear row index for virtualized rows, byte-level search, cancellation and stale-result guards, rows painted by PaintedRowText, and the handoff to the Changes view.
tags: [payload, viewer, json, formatting, search, virtualization, inspect]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:57:28.618Z
sources:
  - id: openwiki-source-3fd91dec6424a340157511c0
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/JsonStreamFormatter.kt
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-45db332eeb9364b0a352a8fe
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadSearch.kt
  - id: openwiki-source-0bfbfb62f649ed7192442dde
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadView.kt
  - id: openwiki-source-fc925268cd09df91d9fc1dad
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/RowIndex.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-83384c6ee78bfad52f1f57ee
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/inspect/PayloadViewer.kt
  - id: openwiki-source-1e20bde5969b8e4b9c969147
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/inspect/RowPainter.kt
  - id: openwiki-source-aa3211525ccd60116317cc8c
    resource: repo://src/test/kotlin/app/mqttdiscover/payload/RowIndexTest.kt
generated: { by: "claude-code", at: "2026-11-28T16:57:28.618Z" }
---

# Payload viewer, formatting and search

The inspect pane shows the selected record's payload raw or formatted (spec §5, decision D4: pure-Compose viewer, no Swing/JavaFX text component; payloads above 1 MB are view-only). All expensive work happens in `PayloadJobs` on two background workers; the UI only renders the visible rows. The third view mode, **Changes**, is not drawn from `PayloadJobs`: for `ViewMode.CHANGES` it returns `None` and releases its formatted copy, and `CompareJobs` takes over (see [Changes view and message diff](../compare/changes-view-and-diff.md)).

## Pipeline

```
InspectPane selection ─► PayloadJobs.show(record, mode, selectionRevision)
     └─ worker: [JsonStreamFormatter] ─► RowIndex.build ─► PayloadView.Ready ─► LazyColumn rows (decoded on demand)
PayloadJobs.find(query) ─► worker: PayloadSearch.find ─► SearchState.Done
```

### `PayloadView`

`None`, `Loading`, `Empty` ("0 bytes"), `NotRetained` (the payload was rejected for size or memory; metadata still shows), or `Ready(src, index, mode, json, gutter, notice)`. `src` is either the original immutable `Payload` or a separate formatted copy; the original is never modified, so Copy all and Copy to publisher always use the original bytes.

## Row index

`RowIndex.build` makes one linear pass over the bytes and records row starts: a row ends after a line break or after `wrapColumns` (100) UTF-8 code points, never inside a code point. It also records the line of each row and whether the row begins inside a JSON string (for highlighting). A single 25 MB minified line therefore costs one scan and becomes ~250,000 rows; the viewer decodes only rows that scroll into view (`rowText`). When the payload is one long line, the gutter shows byte offsets instead of line numbers, with an info notice above the edit limit.

## Painted rows

Payload rows and their gutter are painted by `PaintedRowText` (`ui/inspect/RowPainter.kt`): each draw builds a Skia paragraph from a shared font collection and text styles, paints it and closes it right away. Compose `Text` per row kept a Skia paragraph and one native style per JSON token alive until the GC collected its wrapper, which pushed resident memory past 7 GB in the off-screen scroll probe over a 25 MB payload; painted rows keep it near 1.25 GB (`docs/evidence/memory.md`, iteration 4). Don't switch rows back to Compose `Text`. `RowPainterTest` compares a painted row (JSON colours and a search-match background) and a right-aligned gutter with Compose `Text` pixel by pixel, and `./gradlew viewerProbe` measures the memory (see [Load harness and release gates](../operations/load-harness-and-release-gates.md)).

## Formatting

`JsonStreamFormatter` is a token-by-token pretty printer over Jackson streaming: no object tree is built, so duplicate keys and exact number lexemes survive and memory is bounded by the output buffer.

- Input larger than the formatting budget (16,000,000 bytes) is declined up front; output that would exceed the budget is declined on overflow (`TooLarge`). The viewer then shows the raw view with "Formatted view isn’t available: … above the … formatting budget. The raw view below is complete."
- Parser limits — nesting over 1,000, numbers over 10,000 digits, keys over 50,000 characters — give `Unsupported`, which is not treated as invalid JSON; the notice names the limit and says the raw view is complete.
- Invalid JSON falls back to text with "Not valid JSON. Showing the payload as text."
- The formatted copy is registered in the payload ledger as `FORMATTED` while shown and released when the next view replaces it, so it counts against the memory budget (see [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)).

## Search

`PayloadSearch.find` is a byte-level scan over the shown source: ASCII letters fold case, all other bytes must match exactly, matches do not overlap, and results are capped at 10,000 (with a "truncated" flag). Each match is mapped to its row by binary search over `rowStarts`.

## Cancellation and stale results

`PayloadJobs` has one slot for the view and one for search:

- A new `show` increments a token, cancels the previous view job and the search, and the new job first waits (non-cancellably) for its predecessor to finish, so formatted copies are released one at a time.
- The formatter checks cancellation every 4,096 tokens; indexing and search every 64 KiB.
- A result is published only if its token is still the latest, so a slow job for an old selection can never overwrite a newer one. Searches are tied to both their own token and the view token.

`PayloadJobsTest` covers cancellation, the stale-result guard and ledger release; `JsonStreamFormatterTest`, `RowIndexTest` and `PayloadSearchTest` cover the algorithms, including the 25 MB single-line case.

## Inspect pane

`InspectPane` shows the exact topic with Copy topic, Copy to publisher, Clear retained message… and Export… (topic export, see [JSON Lines export](../export/json-lines-export.md)), the metadata grid (receive time, size, QoS, retain, MQTT 5 properties and User Properties in received order), the history column, and the `PayloadViewer` (Raw/Formatted/Changes toggle, find, size/row summary, Copy all). In Changes the history column marks the predecessor and offers "Compare with…", and the toolbar has Copy diff. Copy all copies the original payload on the IO dispatcher. Selecting a history entry pins it; see [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md).

## Related pages

- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
- [Changes view and message diff](../compare/changes-view-and-diff.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
