---
type: subsystem
title: Changes view and message diff
description: How the Inspect pane's Changes view compares the shown message with its predecessor or a held base — selection state on the state owner, the one-at-a-time CompareJobs chain with COMPARE ledger holds, the budgeted java-diff-utils line diff, the CompareView states and Copy diff.
tags: [compare, diff, changes-view, inspect, ledger, cancellation, slice-5]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T10:12:17.607Z
sources:
  - id: openwiki-source-2cc3486bb0acf7feb537c94b
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/CompareJobs.kt
  - id: openwiki-source-d5145c9f858b57587ad0c898
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/DiffResult.kt
  - id: openwiki-source-9d6490da36522ee3358feaed
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/DiffText.kt
  - id: openwiki-source-714fb77d552436d7077aca93
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/TextDiff.kt
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-dd573999fc6350d7f4415b4d
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/Selection.kt
  - id: openwiki-source-bf3d0f04449fd4c231ab8a2d
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/inspect/InspectController.kt
  - id: openwiki-source-f552c63bf9529e884a3ba03b
    resource: repo://src/test/kotlin/app/mqttdiscover/runtime/SelectionBaseTest.kt
  - id: openwiki-source-9df41a7f1754a4e84617fb22
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/inspect/InspectControllerTest.kt
generated: { by: "claude-code", at: "2026-12-25T10:12:17.607Z" }
---

# Changes view and message diff

Slice 5 (decision D33, design `docs/superpowers/specs/2026-11-28-slice-5-diff-export-design.md`) adds a third Inspect view next to Raw and Formatted: **Changes**, a unified line diff of the shown message against an older one. The code lives in `compare` (`CompareJobs`, `TextDiff`, `DiffResult`, `CompareView`, `DiffText`), the selection side in `runtime/Selection.kt`, and the UI in `ui/inspect/DiffViewer.kt`, `HistoryColumn.kt` and `InspectPane.kt`.

## What is compared: predecessor or base

The comparison target is chosen on the state-owner thread, inside `Selection.snapshot`, so it is always consistent with the history the user sees:

- **Predecessor (default).** The next older entry after the shown record in the topic's newest-first history. The history list marks it (`previousReceiveId`). If there is none, the view says "No earlier message in history to compare with."
- **Base.** "Compare with…" on a history entry calls `StateOwner.setBase(receiveId)`. `Selection.setBase` finds the record in the topic's history (or the node's latest value), takes a `COMPARE` ledger hold and pins it in history. While a base is set it replaces the predecessor, and the base slot above the history list shows it, including whether it is still in history: a base that history has evicted keeps working because the ledger hold keeps its payload. Comparing the base with itself shows "This is the base."

`SelectionSnapshot` carries `base`, `compareWith` and a `compareRevision` that `trackCompared` bumps only when the shown record, the comparison target or the base change by identity, so new traffic on other topics does not restart a diff. Selecting another path, clearing the workspace and an environment reset release the base (`clearBase`), and pin/base share the history pin correctly: unpinning one does not unpin a record the other still holds.

`ViewMode` gained `CHANGES`. In that mode `PayloadJobs` shows nothing and releases its formatted copy, and the workspace's `InspectController` drives its `CompareJobs` instead (D51): leaving Changes, or inspecting another topic (which also resets the mode to Formatted), calls `compareJobs.stop()`, and entering Changes or a new `compareRevision` while in Changes calls `compareJobs.show(shown, compareWith, against, compareRevision)`, with `against` = base when one is set, otherwise the previous message. The controller does this only while `App` follows it, so a background tab computes no diff.

## CompareJobs: one job at a time

Each workspace has its own `CompareJobs` (D34). It runs on `Dispatchers.Default.limitedParallelism(1)` in a supervisor scope that is a child of the workspace scope, and publishes a `StateFlow<CompareView>`. Every `show` or `stop` increments a token, cancels the previous job and launches a new one that first joins its predecessor and releases all holds the predecessor took, both under `NonCancellable`. The job is started `CoroutineStart.ATOMIC`, so a request cancelled before it is dispatched still joins and releases instead of overtaking a running job (a review finding fixed in `5cfca10`). A result is written to the view only while its token is still the latest one, so a stale diff never shows for a selection the user has left.

A job:

1. Answers trivial cases without work: no shown record (`None`), no target (`NoPredecessor`), same record (`SameAsBase`), and a side whose payload was not kept (`Declined` "the payload was not kept…").
2. Publishes `Loading`. If either side is not valid UTF-8 it returns `NeedsText` ("Changes requires UTF-8 text. View the original bytes in Hex or Base64.") without diffing.
3. Takes one of the application's two heavy-work permits and reserves transient memory for the formatted copies and diff rows (`withTransient`, a multiple of both payload sizes); when the transient envelope is short the result is `Declined` for lack of memory. See [Shared resource budget](../workspaces/shared-resource-budget.md).
4. Holds both records as `Holder.COMPARE` on the owner thread through `MemoryGovernor.hold`, which may evict history first and can refuse (then `Declined`).
5. Formats both sides with `JsonStreamFormatter` within `RuntimeLimits.formatBudgetBytes`. If both are JSON, the formatted copies are compared (and held as `COMPARE`); otherwise, or when either side is over the budget, the raw payloads are compared.
6. Runs `TextDiff.compare` and holds the resulting rows as `COMPARE` with the result's estimated size, then publishes `Ready`; a refused hold turns the result into `Declined`.

All holds are released by the next request, by `stop()` or when the workspace closes (`releaseAfterClose`), so the payload ledger accounts for everything the Changes view keeps alive. See [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md).

## TextDiff: budgets around java-diff-utils

The engine is `io.github.java-diff-utils:java-diff-utils` 4.18 (`gradle/libs.versions.toml`). It cannot be interrupted, so `TextDiff` bounds its input instead and checks `isActive` before splitting, before diffing and after diffing (returning `DiffResult.Cancelled`). `DiffLimits` defaults:

| Limit | Default | When exceeded |
| --- | --- | --- |
| `maxBytesPerSide` | 16,000,000 | declined: "each side is limited to …" |
| `maxLinesPerSide` | 50,000 | declined |
| `maxLineLength` | 10,000 characters | declined: "a single line is longer than …" |
| `maxOutputRows` | 20,000 | output truncated |
| `maxOutputBytes` | 8 MiB (estimated as 2 bytes per char + 48 per row) | output truncated |
| `context` | 3 lines | unchanged runs beyond it collapse into one `GAP` row |

Input must be strict UTF-8 (otherwise "the payload is not UTF-8 text"); lines are split on `\n` with a trailing `\r` removed, so Windows and Unix line endings compare equal. Rows are `SAME`, `REMOVED`, `ADDED` or `GAP` with 1-based line numbers per side; `changedLines` sums the larger of removed/added per change, and `identical` means no deltas.

## Showing and copying

`CompareView` is `None`, `Loading`, `NoPredecessor`, `SameAsBase`, `Declined(reason)`, `NeedsText` or `Ready(against, from, to, formattedJson, result)`. `DiffViewer` paints `Ready` rows in a virtualized list like payload rows: a line-number gutter (left number for removed rows, right otherwise), a −/+ marker and JSON highlighting when both sides were formatted. Gap rows read "… N unchanged lines …"; a truncated result ends with "Showing the first N changes."

**Copy diff** renders `DiffText.render`: a heading `Changes HH:mm:ss.SSS → HH:mm:ss.SSS` (with "(vs base)" for a base) followed by `  `, `- ` and `+ ` prefixed rows, and is put on the clipboard off the UI thread.

## Tests

- `TextDiffTest`: identical input, one changed value, context and gaps, every input budget (including two 25 MB inputs declined quickly and invalid UTF-8), both output truncations, cancellation, nested JSON hunks, CRLF.
- `CompareJobsTest`: JSON formatted before diffing, raw fallback, the trivial states, an evicted base still comparing, rapid requests publishing only the last result with no holds left, a request cancelled before it starts, not-kept payloads.
- `SelectionBaseTest`: predecessor choice, base surviving eviction, `compareRevision` bumping only on real changes, base released on select/clear/reset.
- `ChangesViewUiTest`: rows, labels, states, the base slot and "Compare with…", and the Changes mode surviving a trip to another tab.

## Related pages

- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
- [JSON Lines export](../export/json-lines-export.md)
