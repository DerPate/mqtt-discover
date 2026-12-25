---
type: architecture
title: Architecture overview
description: How the MQTT Discover desktop app is put together — one process, a one-way data flow from HiveMQ callbacks through a bounded ingress queue, a single-threaded state owner and a periodic UI bridge to Compose, off-thread payload, compare and export jobs, and connection generations isolating environments.
tags: [architecture, threading, data-flow, composition-root, generation]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-2cc3486bb0acf7feb537c94b
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/CompareJobs.kt
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-fc946a50e2084ae5d1744dee
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/ConnectionManager.kt
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-561d75789d0e99c1d25dfd0e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt
  - id: openwiki-source-b86f451544d764b172bb63e2
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-bf3d0f04449fd4c231ab8a2d
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/inspect/InspectController.kt
  - id: openwiki-source-afb0bae42e0ef04c636da500
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceHost.kt
  - id: openwiki-source-e260ffa1d5ed6bacdec5faca
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreens.kt
  - id: openwiki-source-65673941638fadedff2d8000
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceUiState.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-da25db2f7b45d7115345517d
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceView.kt
  - id: openwiki-source-de1e12adbba076f168bac15a
    resource: repo://src/test/kotlin/app/mqttdiscover/AppGraphTest.kt
  - id: openwiki-source-d9caf02bb666ce43abd11fb0
    resource: repo://src/test/kotlin/app/mqttdiscover/LayeringTest.kt
  - id: openwiki-source-9df41a7f1754a4e84617fb22
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/inspect/InspectControllerTest.kt
  - id: openwiki-source-0bcca9aadb6aba9e1a56295e
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreensTest.kt
  - id: openwiki-source-03b874addcf613a93bae569d
    resource: repo://src/test/kotlin/app/mqttdiscover/workspace/WorkspaceViewTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Architecture overview

MQTT Discover (package `app.mqttdiscover`) is a single Kotlin/Compose Desktop process (spec §6, §16). There are no services and no DI framework: `AppGraph` is the composition root and wires every component by hand. Packages follow responsibilities: `core` (value types), `profiles`, `tls`, `mqtt`, `runtime`, `payload`, `compare`, `export`, `publisher`, `workspace`, `diag`, `tour` (the in-process sample broker for the guided tour), `update` (the release update check) and `ui` (with `ui.theme` for colours and `ui.tour` for the tour overlay).

Since D34 the app holds up to four **workspaces** side by side, one per open profile tab. `AppGraph` keeps only what the whole process shares; each `WorkspaceRuntime` owns its own connection, ingress queue, state owner, UI bridge, jobs and publisher (see [Workspaces and tabs](../workspaces/workspace-runtime-and-tabs.md)).

## Data flow

Within one workspace, data moves in one direction:

```
HiveMQ callback ─► ConnectionManager sink ─► IngressQueue ─► StateOwner (one thread) ─► UiBridge tick (250 ms) ─► Compose UI
                                                              │                                ▲
                                                              ├─ immutable MessageRecord ─► PayloadJobs ──────────────┤
                                                              ├─ shown + compareWith ────► CompareJobs ───────────────┤
                                                              └─ records in scope ───────► JsonLinesExporter (IO) ─► .jsonl file
Compose UI ─► commands (connect, subscribe, select, pin, set base, expand, search, send, export) ─► the selected workspace's
             ConnectionManager / WorkspaceView (→ StateOwner + refresh) / InspectController / PublishService / exporter
```

- **Callback.** The HiveMQ adapter turns each PUBLISH into an immutable `MessageRecord` (receive id, generation, exact topic, wall-clock and monotonic receive time, payload, QoS, retain, MQTT 5 properties). The connection manager forwards it to its sinks only while the delivering transport is still the current attempt and the record's generation matches. The runtime installs one sink that counts the delivery for diagnostics and offers it to its ingress queue; the callback never blocks.
- **Ingress queue.** A bounded hand-off by count and bytes, also charged against the application-wide queue envelope. When it overflows, the workspace's own oldest records are dropped and counted as ingress loss.
- **State owner.** The only mutator of the workspace's topic index, history, payload ledger, topic search query and selection (including the pin and the comparison base). It drains the queue in batches on a dedicated thread (`state-owner-<workspace>`). Everything else reads state through `withState`, which runs on that same thread.
- **UI bridge.** Every flush interval (250 ms by default) it builds a complete `UiRevision` on the state-owner thread and publishes it in a `StateFlow`. Compose collects that flow; because every revision is a full snapshot, a skipped revision loses nothing. Only the selected workspace is composed; the others keep receiving.
- **Payload and compare workers.** Formatting, row indexing, search and the Changes diff run on limited `Dispatchers.Default` views and never touch runtime state directly. Their expensive steps also take one of two process-wide heavy-work permits and reserve transient memory first (see [Shared resource budget](../workspaces/shared-resource-budget.md)).
- **Exporter.** An export snapshots and holds its records in one `withState` call, then writes the file on `Dispatchers.IO` (see [JSON Lines export](../export/json-lines-export.md)).

See [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md) for the mechanics.

## Seams between the UI and a workspace

Since D51 the screen reaches a workspace through a few modules instead of wiring the runtime by hand in `App`:

- **`WorkspaceView`** is the only way the tree and Inspect change view state (select, expand, collapse, topic query, pin, follow latest, base). Each command is queued on the state owner and then triggers an immediate UI refresh, so the screen never waits for the next 250 ms tick.
- **`WorkspaceRuntime.connect`** is the only way to connect a workspace (D53). It applies subscription edits that were saved while the workspace was connected, then connects; an automatic reconnect keeps the session's subscriptions.
- **`Publishing`** (package `publisher`, one per workspace) holds the draft, payload files, saved messages, Recent sends and which library dialog is open, and exposes them as one `PublishState` and one set of `PublishActions`. The Publish tab only renders it (see [Publisher and outcomes](../publisher/publishing-and-outcomes.md)).
- **`WorkspaceUiState`** (package `ui.workspace`) is the screen state of one workspace: tree selection, right tab, notice line, export dialog, inspector and tree actions. `WorkspaceHost` keeps one per open workspace in `WorkspaceScreens` and drops it when the workspace closes, so it outlives the tab's composition but not the workspace.
- **`InspectController`** (in `WorkspaceUiState`) owns the inspected topic's search, view mode and JSON folds and drives `PayloadJobs` and `CompareJobs` from the selection. `App` runs its `follow()` only while composed, so a workspace in a background tab decodes nothing; the search, mode and folds reset when another topic is inspected and stay when the same one comes back.
- **`SavedSettings`** (package `profiles`, owned by `AppGraph`) holds the saved settings — profiles, theme, window, open tabs, kept tree layouts — and is the only writer of their file (see [Profiles and saved settings](../configuration/profiles.md)).

The layering runs one way: `workspace` and `publisher` never import `ui`. `LayeringTest` scans their sources and fails on any `import app.mqttdiscover.ui…`. The same test fails when any main source other than `WorkspaceRuntime` calls `connections.connect(`, so `WorkspaceRuntime.connect` stays the only way to connect a workspace. Native file dialogs reach `Publishing` through the `PayloadFileChooser` port, which `Main` fills with the Swing adapter (tests and load runs get `PayloadFileChooser.NONE`).

## Threading contexts

| Context | What runs there |
| --- | --- |
| HiveMQ client threads | The callback only: build the record, check attempt and generation, offer to the queue |
| `state-owner-<id>` thread (one per workspace) | All runtime mutation, ledger holds and releases, the UI bridge build, `withState` readers, reclaim requests from other workspaces |
| `Dispatchers.Default` (limited to 2 per workspace) | Payload jobs; heavy steps share the application's two heavy-work permits |
| `Dispatchers.Default` (limited to 1 per workspace) | Compare jobs (JSON formatting of both sides, then the line diff) |
| `Dispatchers.IO` | TLS material loading, profile and saved-message file I/O, payload files, export writing, the diagnostics report writer, shutdown on window close |
| Swing EDT | Compose rendering and input |

## Composition root and lifetime

`Main.kt` initialises logging, applies the display scale, copies profiles of the former `mqtt-explorer` once, builds an `AppGraph` (with the Swing file chooser), starts the release update check, sets the saved theme on `Tokens.theme`, restores the saved tabs (disconnected; an older document opens its last active profile) and opens the window. The window gets the Windows title-bar colours (re-applied when the theme changes), a minimum size and the window geometry log, and renders `WorkspaceHost` inside `AppTheme` (see [Themes, layout and window](../ui/themes-and-window.md)). Closing the window saves its size and the tree split through `SavedSettings.saveOnClose`, then runs `AppGraph.shutdown()` on `Dispatchers.IO` and exits.

`AppGraph` owns an application `CoroutineScope` (supervisor job on `Dispatchers.Default`) and the shared parts: the session secrets, the saved settings (`SavedSettings`, read from its private settings store when the graph is built; also the source of profile names for every workspace), the saved-message store, the release update check (one per process, nothing fetched until `startReleaseUpdateCheck`; see [About and update hint](../ui/about-and-update-hint.md)), the TLS loader, diagnostics recorders, the `AppResourceBudget` with its `WorkspacePressureCoordinator`, the recent-sends `RecallPool`, the `ClientIdentityReservations`, the process memory sampler, the `PayloadFileChooser` and the `WorkspaceRegistry`. The registry creates runtimes through `createWorkspace`, which hands the tour's sample profile (`TourSample.PROFILE_ID`) the in-process `SampleBroker` connection factory and every other profile the HiveMQ factory (see [First start and guided tour](../ui/first-start-and-tour.md)); each runtime registers itself so diagnostics can report per-workspace counters. Inside a runtime, `CompareJobs` and `PayloadJobs` are children of the workspace scope, and a workspace reset (a new generation) invalidates intents, clears runtime state and resets the publisher draft; the screen state clears its tree selection on the same reset.

`shutdown()` records the final status counters, writes the diagnostics report if enabled, then closes every workspace (connection first, then its jobs, holds and state thread), clears session secrets and cancels the application scope. The window's close handler runs it off the UI thread and exits when it returns.

## Generations, attempts and workspace intents

A `Generation` is a monotonically increasing connection id per workspace. Connecting a different profile in the same workspace, or `switchTo`, increments it and emits a workspace reset before the new connection starts. Each automatic reconnect is a new **attempt** inside the same generation. Isolation is enforced twice: the connection's listener drops callbacks from a transport that is no longer the current attempt or from an older generation, and the state owner ignores queued records from any other generation.

Asynchronous work that ends in the UI (sends, file loads, recalls) captures a `WorkspaceIntent` (workspace, generation, attempt, revision); the runtime applies a result only while that intent is current, so a late completion never lands in another tab or after a reset. Publishing is bound to the connection captured at send time (see [Publisher and outcomes](../publisher/publishing-and-outcomes.md)). `IsolationIT` switches between two brokers 20 times in 10 s; `WorkspaceIsolationIT` and `WorkspaceIntentTest` check that two tabs on the same broker and topics keep their trees, operations, exports and recovery apart.

## Related pages

- [Workspaces and tabs](../workspaces/workspace-runtime-and-tabs.md)
- [Shared resource budget](../workspaces/shared-resource-budget.md)
- [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
- [Changes view and message diff](../compare/changes-view-and-diff.md)
- [JSON Lines export](../export/json-lines-export.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
- [Themes, layout and window](../ui/themes-and-window.md)
- [First start and guided tour](../ui/first-start-and-tour.md)
- [About dialog and release update hint](../ui/about-and-update-hint.md)
