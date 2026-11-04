---
type: architecture
title: Architecture overview
description: How the MQTT Explorer desktop app is put together — one process, a one-way data flow from HiveMQ callbacks through a bounded ingress queue, a single-threaded state owner and a periodic UI bridge to Compose, with connection generations isolating environments.
tags: [architecture, threading, data-flow, composition-root, generation]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T10:37:29.057Z
sources:
  - id: openwiki-source-fff836af5bcd52e8a5a5a30b
    resource: repo://src/main/kotlin/app/mqttexplorer/AppGraph.kt
  - id: openwiki-source-b0505cdf57ca76bc43011b97
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/ConnectionManager.kt
  - id: openwiki-source-355880f5bdc82fa00b1a1948
    resource: repo://src/main/kotlin/app/mqttexplorer/payload/PayloadJobs.kt
  - id: openwiki-source-61c8f349cb3a3528dec5cc46
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/StateOwner.kt
  - id: openwiki-source-cc242a05b3a138a87e76487b
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/UiBridge.kt
generated: { by: "claude-code", at: "2026-11-04T10:37:29.057Z" }
---

# Architecture overview

MQTT Explorer is a single Kotlin/Compose Desktop process (spec §6, §16). There are no services and no DI framework: `AppGraph` is the composition root and wires every component by hand. Packages follow responsibilities: `core` (value types), `profiles`, `tls`, `mqtt`, `runtime`, `payload`, `publisher`, `diag` and `ui`.

## Data flow

Data moves in one direction:

```
HiveMQ callback ─► ConnectionManager sink ─► IngressQueue ─► StateOwner (one thread) ─► UiBridge tick (250 ms) ─► Compose UI
                                                              │                                ▲
                                                              └─ immutable MessageRecord ─► PayloadJobs (2 workers) ─┘
Compose UI ─► commands (connect, subscribe, select, expand, send) ─► ConnectionManager / StateOwner / PublishService
```

- **Callback.** The HiveMQ adapter turns each PUBLISH into an immutable `MessageRecord` (receive id, generation, exact topic, wall-clock and monotonic receive time, payload, QoS, retain, MQTT 5 properties). The connection manager forwards it to its sinks only if the record's generation is still the current one. `AppGraph` installs one sink that counts the delivery for diagnostics and offers it to the ingress queue; the callback never blocks.
- **Ingress queue.** A bounded hand-off by count and bytes. When it overflows, the oldest records are dropped and counted as ingress loss.
- **State owner.** The only mutator of the topic index, history, payload ledger and selection. It drains the queue in batches on a dedicated single thread. Everything else reads state through `withState`, which runs on that same thread.
- **UI bridge.** Every flush interval (250 ms by default) it builds a complete `UiRevision` on the state-owner thread and publishes it in a `StateFlow`. Compose collects that flow; because every revision is a full snapshot, a skipped revision loses nothing.
- **Payload workers.** Formatting, row indexing and search run on `Dispatchers.Default.limitedParallelism(2)` and never touch runtime state directly.

See [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md) for the mechanics.

## Threading contexts

| Context | What runs there |
| --- | --- |
| HiveMQ client threads | The callback only: build the record, check the generation, offer to the queue |
| `state-owner` thread | All runtime mutation, the UI bridge build, `withState` readers |
| `Dispatchers.Default` (limited to 2) | Payload jobs |
| `Dispatchers.IO` | TLS material loading, profile file I/O, the diagnostics report writer |
| Swing EDT | Compose rendering and input |

## Composition root and lifetime

`Main.kt` initialises logging, builds an `AppGraph`, loads the profiles document and opens the window. `AppGraph` owns an application `CoroutineScope` (supervisor job on `Dispatchers.Default`), starts the state owner and the UI bridge, registers the ingress sink, optionally starts the diagnostics report, and links workspace resets: when the connection manager starts a new generation, the state owner clears the workspace and the publisher discards its draft. `shutdown()` disconnects (bounded to 2 s), clears session secrets, cancels the scope, closes the state thread, and then writes the final diagnostics report if enabled.

## Generations: environment isolation

A `Generation` is a monotonically increasing connection id. A profile switch increments it before any replacement traffic is accepted, and emits a workspace reset. Isolation is enforced twice: the connection's listener drops callbacks whose generation is no longer current, and the state owner ignores any queued record from an older generation. Publishing is bound to the connection captured at send time (see [Publisher and outcomes](../publisher/publishing-and-outcomes.md)). `IsolationIT` switches between two brokers 20 times in 10 s and checks that no tree, history or revision ever mixes the two prefixes.

## Related pages

- [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
