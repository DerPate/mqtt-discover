---
type: architecture
title: Architecture overview
description: How the MQTT Discover desktop app is put together — one process, a one-way data flow from HiveMQ callbacks through a bounded ingress queue, a single-threaded state owner and a periodic UI bridge to Compose, off-thread payload, compare and export jobs, and connection generations isolating environments.
tags: [architecture, threading, data-flow, composition-root, generation]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:50:52.096Z
sources:
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-2cc3486bb0acf7feb537c94b
    resource: repo://src/main/kotlin/app/mqttdiscover/compare/CompareJobs.kt
  - id: openwiki-source-fc946a50e2084ae5d1744dee
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/ConnectionManager.kt
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-561d75789d0e99c1d25dfd0e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt
  - id: openwiki-source-b86f451544d764b172bb63e2
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt
generated: { by: "claude-code", at: "2026-11-28T16:50:52.096Z" }
---

# Architecture overview

MQTT Discover (package `app.mqttdiscover`) is a single Kotlin/Compose Desktop process (spec §6, §16). There are no services and no DI framework: `AppGraph` is the composition root and wires every component by hand. Packages follow responsibilities: `core` (value types), `profiles`, `tls`, `mqtt`, `runtime`, `payload`, `compare`, `export`, `publisher`, `diag` and `ui`.

## Data flow

Data moves in one direction:

```
HiveMQ callback ─► ConnectionManager sink ─► IngressQueue ─► StateOwner (one thread) ─► UiBridge tick (250 ms) ─► Compose UI
                                                              │                                ▲
                                                              ├─ immutable MessageRecord ─► PayloadJobs (2 workers) ─┤
                                                              ├─ shown + compareWith ────► CompareJobs (1 worker) ───┤
                                                              └─ records in scope ───────► JsonLinesExporter (IO) ─► .jsonl file
Compose UI ─► commands (connect, subscribe, select, pin, set base, expand, send, export) ─► ConnectionManager / StateOwner / PublishService / exporter
```

- **Callback.** The HiveMQ adapter turns each PUBLISH into an immutable `MessageRecord` (receive id, generation, exact topic, wall-clock and monotonic receive time, payload, QoS, retain, MQTT 5 properties). The connection manager forwards it to its sinks only if the record's generation is still the current one. `AppGraph` installs one sink that counts the delivery for diagnostics and offers it to the ingress queue; the callback never blocks.
- **Ingress queue.** A bounded hand-off by count and bytes. When it overflows, the oldest records are dropped and counted as ingress loss.
- **State owner.** The only mutator of the topic index, history, payload ledger and selection (including the pin and the comparison base). It drains the queue in batches on a dedicated single thread. Everything else reads state through `withState`, which runs on that same thread.
- **UI bridge.** Every flush interval (250 ms by default) it builds a complete `UiRevision` on the state-owner thread and publishes it in a `StateFlow`. Compose collects that flow; because every revision is a full snapshot, a skipped revision loses nothing.
- **Payload workers.** Formatting, row indexing and search run on `Dispatchers.Default.limitedParallelism(2)` and never touch runtime state directly.
- **Compare worker.** The Changes view's diff runs one job at a time on `Dispatchers.Default.limitedParallelism(1)`; it takes and releases its ledger holds through `withState` (see [Changes view and message diff](../compare/changes-view-and-diff.md)).
- **Exporter.** An export snapshots and holds its records in one `withState` call, then writes the file on `Dispatchers.IO` (see [JSON Lines export](../export/json-lines-export.md)).

See [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md) for the mechanics.

## Threading contexts

| Context | What runs there |
| --- | --- |
| HiveMQ client threads | The callback only: build the record, check the generation, offer to the queue |
| `state-owner` thread | All runtime mutation, ledger holds and releases, the UI bridge build, `withState` readers |
| `Dispatchers.Default` (limited to 2) | Payload jobs |
| `Dispatchers.Default` (limited to 1) | Compare jobs (JSON formatting of both sides, then the line diff) |
| `Dispatchers.IO` | TLS material loading, profile file I/O, export file writing, the diagnostics report writer |
| Swing EDT | Compose rendering and input |

## Composition root and lifetime

`Main.kt` initialises logging, builds an `AppGraph`, loads the profiles document and opens the window. `AppGraph` owns an application `CoroutineScope` (supervisor job on `Dispatchers.Default`), starts the state owner and the UI bridge, registers the ingress sink, optionally starts the diagnostics report (`-Dmqttdiscover.report=<file>`), and links workspace resets: when the connection manager starts a new generation, the state owner clears the workspace and the publisher discards its draft. `CompareJobs` and `JsonLinesExporter` are built there too; the exporter launches its jobs in the application scope, `CompareJobs` keeps its own supervisor scope. `shutdown()` disconnects (bounded to 2 s), clears session secrets, cancels the scope, closes the state thread, and then writes the final diagnostics report if enabled.

## Generations: environment isolation

A `Generation` is a monotonically increasing connection id. A profile switch increments it before any replacement traffic is accepted, and emits a workspace reset. Isolation is enforced twice: the connection's listener drops callbacks whose generation is no longer current, and the state owner ignores any queued record from an older generation. Publishing is bound to the connection captured at send time (see [Publisher and outcomes](../publisher/publishing-and-outcomes.md)). `IsolationIT` switches between two brokers 20 times in 10 s and checks that no tree, history or revision ever mixes the two prefixes.

## Related pages

- [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
- [Changes view and message diff](../compare/changes-view-and-diff.md)
- [JSON Lines export](../export/json-lines-export.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
