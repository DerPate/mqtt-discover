---
type: architecture
title: History, payload ledger and memory governor
description: How received payloads are shared and counted once across history, latest values, pins, drafts and formatted views; how bounded session history evicts; how the memory governor admits, evicts or declines a payload; and how the 4 GB process envelope is divided.
tags: [memory, history, payload-ledger, eviction, budget]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-91cbb74f96608b0aa0c87839
    resource: repo://docs/evidence/memory.md
  - id: openwiki-source-90fa7e4c9572b5c6ef6a884a
    resource: repo://src/main/kotlin/app/mqttexplorer/core/Payload.kt
  - id: openwiki-source-74232f4d0c2820e48dd8ff1b
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/HistoryStore.kt
  - id: openwiki-source-d8d1df91fe172f793c3bd296
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/MemoryGovernor.kt
  - id: openwiki-source-a1f998e259b451c2ea226cb5
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/PayloadLedger.kt
  - id: openwiki-source-f475324ff89bef1be11a487d
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/Selection.kt
  - id: openwiki-source-61c8f349cb3a3528dec5cc46
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/StateOwner.kt
  - id: openwiki-source-c25dd4e22d4ec554cfa7dd19
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/TopicIndex.kt
generated: { by: "claude-code", at: "2026-11-04T09:08:33.213Z" }
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T10:37:29.057Z
---

# History, payload ledger and memory governor

All three components live in `runtime` and are mutated only on the state-owner thread (see [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)).

## Shared immutable payloads

`Payload` wraps a byte array the MQTT adapter hands over with `takeOwnership`; it never exposes the array (`copyBytes`, `copyRange`, `byteAt` only). The same `Payload` object is referenced by the history entry, the topic's latest value, a pinned selection, a publish draft of the original bytes, and the viewer — no copies.

## Payload ledger

`PayloadLedger(budgetBytes)` counts each distinct payload **once**, keyed by identity (two deliveries with equal bytes are two allocations). Each payload carries a hold count per `Holder`: `HISTORY`, `LATEST`, `PINNED`, `DRAFT`, `FORMATTED`. `usedBytes` grows on the first hold and shrinks when the last hold is released, so removing a history entry does not free a payload that the latest value or a draft still references (spec §15 step 3). The ledger also tracks how many payloads each holder keeps *alone*, so eviction can skip work that would free nothing. The budget is `RuntimeLimits.payloadBudgetBytes`, 512 MiB by default.

`FORMATTED` holds come from the viewer's formatted copy and `DRAFT` from a publish draft that keeps original bytes (see [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)).

## History

`HistoryStore` keeps session-only history in arrival order plus an index per exact topic (newest first for the UI). It is bounded by count (`historyMaxCount`, 100,000 across all topics); exceeding the cap removes the oldest entry. Every removal — by count cap or by memory pressure — increments `evicted`, which feeds "Evicted N" in the status strip. Eviction never changes message counters in the tree. Clear workspace and an environment switch clear history and reset `evicted`.

## Admission: the memory governor

For each record the state owner applies to a tracked topic, `MemoryGovernor.admit` makes room before the payload is stored:

1. Evict the **oldest unpinned history entry whose payload only history keeps** (so the eviction actually frees bytes). Repeat while over budget.
2. If no such entry exists, drop the **least recently active latest payload** in the tree: the node keeps its metadata and shows "not kept" as preview; counted as "Latest payloads dropped".
3. If neither frees enough, **decline** the payload: the record is kept with `payload = null` (metadata, size and a not-retained marker), counted as "Payloads not kept".

A payload larger than the whole budget is declined immediately. Separately, the ingress queue declines payloads above `maxPayloadBytes` (25 MiB) at the callback. A declined payload is never truncated, so it can never be republished as if complete. Deliveries to untracked topics (topology limit reached) skip admission entirely.

## Pinning

Selecting a history entry pins it: `Selection` takes a `PINNED` ledger hold and marks the entry pinned in history, so memory-pressure eviction skips it and the payload survives until Back to latest, another selection, or a reset. The pane shows how many newer messages arrived since the pin. The count cap can still drop the history entry itself; the pinned payload stays held.

## The 4 GB envelope

The spec's ceiling is 4,000,000,000 resident bytes for the whole process, not heap (spec §6). The split adopted in slice 4 (decision D15):

| Part | Bound |
| --- | --- |
| Java heap | `-Xmx2g`, with `-XX:SoftMaxHeapSize=1g` so generational ZGC (`-XX:+UseZGC`) aims to stay near 1 GB and only grows beyond it under pressure (payload budget 512 MiB, ingress queue 128 MiB, topology, history metadata, formatter output up to 16 MB, UI) |
| Direct buffers (Netty, TLS) | `-XX:MaxDirectMemorySize=512m` |
| Native, Compose/Skia, thread stacks, metaspace | remaining headroom; `-XX:TrimNativeHeapInterval=5000` returns freed native memory to the OS on Linux |

`-XX:+ExitOnOutOfMemoryError` makes a heap exhaustion end the process instead of leaving it half-working. ZGC also uncommits heap that stays unused for 5 minutes, so a long-open client gives memory back.

Native memory matters more than it looks: every visible payload row is a Skia paragraph with one style span per JSON token, and the native objects behind it are freed only when the GC collects their Java wrappers. Scrolling hard through a 25 MB JSON payload therefore raises resident memory by over 1 GB until the next collections; the soft heap limit makes those collections come sooner and the native trim hands the memory back afterwards. Measured runs, the diagnosis and the remaining peak (about 2.6 GB while scrolling) are in `docs/evidence/memory.md`; resident memory is read with OSHI (see [Diagnostics and logging](../operations/diagnostics-and-logging.md)). Fewer native objects per row is a backlog item.

## Tests

`PayloadLedgerTest` (shared counting, sole-holder tracking), `HistoryStoreTest` (cap, eviction freeing only history-only payloads, pins), `MemoryGovernorTest` (eviction order and decline), `SelectionTest`, `UiBridgeMemoryTest`, `StateOwnerTest` ("an untracked delivery never costs memory admission") and `OverloadOutcomesTest` (each outcome only moves its own counter).

## Related pages

- [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)
- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
