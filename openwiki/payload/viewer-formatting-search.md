---
type: architecture
title: Payload viewer, formatting and search
description: How payloads up to 25 MB are inspected without blocking the UI — the code-point-safe RowIndex for the virtualized viewer, the streaming JSON formatter with a byte budget, byte-level search, and PayloadJobs, which cancels stale work and never publishes an outdated result.
tags: [payload, json, viewer, search, cancellation, large-messages]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-8888dd1a4abdcd1e7fcff70a
    resource: repo://src/main/kotlin/app/mqttexplorer/payload/JsonStreamFormatter.kt
  - id: openwiki-source-355880f5bdc82fa00b1a1948
    resource: repo://src/main/kotlin/app/mqttexplorer/payload/PayloadJobs.kt
  - id: openwiki-source-71e09a34c9020f50c2b3dab9
    resource: repo://src/main/kotlin/app/mqttexplorer/payload/PayloadSearch.kt
  - id: openwiki-source-08f169e31fcbf88d1d1caaf3
    resource: repo://src/main/kotlin/app/mqttexplorer/payload/RowIndex.kt
  - id: openwiki-source-bef0e289176915ea8de54fb9
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/App.kt
  - id: openwiki-source-bd83c8f6b7b8f3987c9d63ef
    resource: repo://src/test/kotlin/app/mqttexplorer/payload/RowIndexTest.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Payload viewer, formatting and search

The inspect pane shows the selected record's payload raw or formatted (spec §5, decision D4: pure-Compose viewer, no Swing/JavaFX text component). All expensive work happens in `PayloadJobs` on two background workers; the UI only renders the visible rows.

## Pipeline

```
InspectPane selection ─► PayloadJobs.show(record, mode, selectionRevision)
     └─ worker: [JsonStreamFormatter] ─► RowIndex.build ─► PayloadView.Ready ─► LazyColumn rows (decoded on demand)
PayloadJobs.find(query) ─► worker: PayloadSearch.find ─► SearchState.Done
```

### `PayloadView`

`None`, `Loading`, `Empty` ("0 bytes"), `NotRetained` (the payload was rejected for size or memory; metadata still shows), or `Ready(src, index, mode, json, gutter, notice)`. `src` is either the original immutable `Payload` or a separate formatted copy; the original is never modified, so Copy all and Copy to publisher always use the original bytes.

## Row index

`RowIndex.build` makes one linear pass over the bytes and records row starts: a row ends after a line break or after `wrapColumns` (100) UTF-8 code points, never inside a code point. It also records the line of each row and whether the row begins inside a JSON string (for highlighting). A single 25 MB minified line therefore costs one scan and becomes ~250,000 rows; the viewer decodes only rows that scroll into view (`rowText`). When the payload is one long line, the gutter shows byte offsets instead of line numbers, with an info notice.

## Formatting

`JsonStreamFormatter` is a token-by-token pretty printer over Jackson streaming: no object tree is built, so duplicate keys and exact number lexemes survive and memory is bounded by the output buffer.

- Input larger than the formatting budget (16,000,000 bytes) is declined up front; output that would exceed the budget is declined on overflow (`TooLarge`). The viewer then shows the raw view with "Formatted view isn’t available: … above the … formatting budget. The raw view below is complete."
- Parser limits — nesting over 1,000, numbers over 10,000 digits, very long keys — give `Unsupported`, which is not treated as invalid JSON.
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

`InspectPane` shows the exact topic with Copy topic, Copy to publisher and Clear retained message…, the metadata grid (receive time, size, QoS, retain, MQTT 5 properties and User Properties in received order), the history column, and the `PayloadViewer` (Raw/Formatted toggle, find, size/row summary, Copy all). Copy all copies the original payload on the IO dispatcher. Selecting a history entry pins it; see [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md).

## Related pages

- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
