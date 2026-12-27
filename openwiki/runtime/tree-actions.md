---
type: subsystem
title: Tree multi-select and actions
description: How the topic tree's multi-selection and context menu work (D28) — Ctrl/Shift selection, a scope of exact topics frozen on the state-owner thread, Clear retained… with one confirmation and a bounded batch bound to the captured connection, Copy latest message with a 64 MB clipboard cap, and the Export entries.
tags: [tree, multi-select, retained, clipboard, batch, context-menu]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-27T15:25:49.617Z
sources:
  - id: openwiki-source-9e40c461229919f2795af29c
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/RetainedClearService.kt
  - id: openwiki-source-e39db9c18617a303a30ee5a6
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/TopicScope.kt
  - id: openwiki-source-fdaa0bb2f15562566aeebb2d
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/LatestCopy.kt
  - id: openwiki-source-8c1cb3abcb16b405c6181221
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreeActions.kt
  - id: openwiki-source-8d40fc2e1032129dd732041d
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreeSelection.kt
  - id: openwiki-source-65673941638fadedff2d8000
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceUiState.kt
  - id: openwiki-source-0bcca9aadb6aba9e1a56295e
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreensTest.kt
generated: { by: "claude-code", at: "2026-12-27T15:25:49.617Z" }
---

# Tree multi-select and actions

Decision D28 (design `docs/superpowers/specs/2026-11-12-tree-multi-select-actions-design.md`) gives the tree a multi-selection and a context menu with **Clear retained…** and **Copy latest message**; slice 5 added **Export messages…** / **Export subtree…** (D33). The code is `ui/tree/TreeSelection.kt`, `TreeActions.kt`, `ClearRetainedDialog.kt`, `LatestCopy.kt`, `runtime/TopicScope.kt` and `publisher/RetainedClearService.kt`.

Each workspace has one `TreeActions`, held in its screen state (`ui.workspace.WorkspaceUiState.tree`, D53) and run on the workspace's scope on the UI dispatcher. The menu hint, the export scope and an open Clear retained dialog therefore survive switching to another tab and back; they go away only when the workspace closes. The selection lives next to it in `WorkspaceUiState` and is cleared on a workspace reset and on Clear. `WorkspaceScreensTest` "an open Clear retained dialog survives switching tabs" checks this on the screen state without composing `WorkspaceHost`, because composing it would open the dialog as a real window, which the headless CI container can't do.

## Selection

`TreeSelection` keeps the selected paths and an **anchor**, the most recently clicked row; the Inspect pane shows the anchor. A plain click selects one row, Ctrl+click toggles a row and moves the anchor, Shift+click selects the visible range from the anchor to the clicked row. A right-click on an unselected row selects only that row first, so the menu always acts on what is highlighted. Selection is separate from expansion and from keyboard navigation (see [Topic index and tree](topic-index-and-tree.md)).

## Scope: what an action applies to

`TopicScope.collect(index, selected)` runs on the state-owner thread (`withState`) and returns the selected exact topics plus every exact topic **below** a selected node, each once, in tree order, together with each topic's latest record. Structural nodes contribute only their descendants. It walks only branches that contain a selection. The result is frozen when the action is chosen: traffic that arrives afterwards does not change what a confirmed action does. Only topics the app has seen are in scope — "Only topics shown in the tree are cleared. Retained messages on topics this client has not received stay on the broker."

Opening the menu computes the scope in the background: the hint reads "1 topic", "N topics including those below" or "No topics with messages", and both entries stay disabled until it is known.

## Clear retained…

1. `TreeActions.clearRetained` captures a `ClearTarget` — profile id and name, generation and the **connection instance** — together with the scope (connection read before state, as in `PublishService`). Without a connected environment nothing happens.
2. `ClearRetainedDialog` asks once: "Send an empty retained message to N topics on <environment>.", how many are below the selected nodes, the first topics and "… and N more". If the connection changed while the dialog was open, it says so and the confirm button is disabled.
3. `RetainedClearService.start` refuses a second batch while one runs, or a target that is no longer current. It sends one zero-byte retained QoS 1 publish per topic (`DraftFactory.retainedClear`), with at most **8** outstanding (its own window, independent of the publisher's limit). Before each publish it checks that the captured connection is still the active one for that profile, so neither a reconnect (same generation, new connection) nor an environment switch ever receives part of a batch; the remaining topics end as "not sent".
4. Progress and the result show in the status strip: "Clearing retained: N of M…" with **Stop**, then "Sent empty retained messages to N topics on <env>; N refused (reason); N outcome unknown; N not sent (stopped)". The wording describes the publishes, not the broker's retained state. **Retry the rest** offers the refused, unknown and not-sent topics again, only on the same environment and through the connection that is active now. A `finally` ends the batch even after an unexpected error, so it never stays running.

Refusals and the batch summary are logged with topics and counts only.

## Copy latest message

`LatestCopy.format` writes, per topic in scope, `## <topic>` and the latest payload as UTF-8 text. A payload that was not kept becomes `<payload not retained (memory limit)>`, a non-UTF-8 payload `<binary payload, N bytes, not copied>`. The text is capped at 64 MiB; when it would overflow, the copy stops at a topic boundary and the notice says "Copied N of M topics; the clipboard limit is 64 MB." Formatting runs on `Dispatchers.Default` and the clipboard write on `Dispatchers.IO`.

## Export

With a single node selected, the menu offers **Export messages…** for a node without children (topic scope) or **Export subtree…** otherwise; with several nodes, no export. See [JSON Lines export](../export/json-lines-export.md).

## Tests

`TreeSelectionTest`, `TopicScopeTest` (descendants once, tree order, structural nodes), `TreeActionsTest` and `TreeActionsFlowTest` (dialog, confirm, retry target), `TreeMenuUiTest` (menu entries, hints, export entries), `WorkspaceScreensTest` (the dialog across a tab switch), `ClearRetainedDialogUiTest`, `LatestCopyTest` (placeholders, cap), `RetainedClearServiceTest` (window of 8, stop, connection change mid-batch, leftovers) and `RetainedClearIT` against HiveMQ CE.

## Related pages

- [Topic index and tree](topic-index-and-tree.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
- [JSON Lines export](../export/json-lines-export.md)
