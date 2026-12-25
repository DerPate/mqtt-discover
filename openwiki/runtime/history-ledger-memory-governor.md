---
type: subsystem
title: History, payload ledger and memory governor
description: How session history, the shared payload ledger and the memory governor keep retained memory bounded — identity-counted holds per holder (history, latest, pin, draft, formatted copy, compare, export), count-capped history, the evict-drop-decline admission order, pinning and the comparison base, and the 4 GB process envelope.
tags: [memory, history, ledger, eviction, budget, jvm]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-91cbb74f96608b0aa0c87839
    resource: repo://docs/evidence/memory.md
  - id: openwiki-source-f0718c1fe2637895737b745b
    resource: repo://src/main/kotlin/app/mqttdiscover/core/Payload.kt
  - id: openwiki-source-60105af08d4b4401554b6944
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/HistoryStore.kt
  - id: openwiki-source-746a853b15c35978b194ca9e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/MemoryGovernor.kt
  - id: openwiki-source-f34b00eedc06e12ce3871551
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/PayloadLedger.kt
  - id: openwiki-source-dd573999fc6350d7f4415b4d
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/Selection.kt
  - id: openwiki-source-561d75789d0e99c1d25dfd0e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt
  - id: openwiki-source-eb27b383f9cec4f4f752745c
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/TopicIndex.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# History, payload ledger and memory governor

All three components live in `runtime` (package `app.mqttdiscover.runtime`), exist once per workspace and are mutated only on that workspace's state-owner thread (see [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)). Since D34 each workspace keeps its own 512 MiB payload budget **and** shares one application-wide storage envelope with the other workspaces; both must fit (see [Shared resource budget](../workspaces/shared-resource-budget.md)).

## Shared immutable payloads

`Payload` wraps a byte array the MQTT adapter hands over with `takeOwnership`; it never exposes the array (`copyBytes`, `copyRange`, `byteAt` only). The same `Payload` object is referenced by the history entry, the topic's latest value, a pinned selection, a comparison base, a publish draft of the original bytes, a running compare or export, and the viewer — no copies.

## Payload ledger

`PayloadLedger(budgetBytes)` counts each distinct payload or property object **once**, keyed by identity (two deliveries with equal bytes are two allocations). Each object carries a hold count per `Holder`: `HISTORY`, `LATEST`, `PINNED`, `DRAFT`, `FORMATTED`, `COMPARE`, `EXPORT`, and `ADMISSION` (the governor's short hold between making room for a delivery and the index and history taking it over). `usedBytes` grows on the first hold and shrinks when the last hold is released; the first hold also takes the bytes from the application storage envelope and the last release returns them, so removing a history entry does not free a payload that the latest value, a draft, a base or an export still references (spec §15 step 3). The ledger also tracks how many objects each holder keeps *alone*, so eviction can skip work that would free nothing; `countHeldBy` counts objects a holder keeps alone or shared (tests use it to prove a holder released everything). `tryRetainMetadata` (and `tryRetain` for payloads) accounts an object by an estimated size — MQTT 5 properties, a diff result — and refuses, without any change, a *new* object that fits neither the workspace budget nor the application envelope; adding a holder to an object that is already counted always succeeds. `retain`/`retainMetadata` are the asserting forms for objects the governor admitted first. The budget is `RuntimeLimits.payloadBudgetBytes`, 512 MiB by default.

Where holds come from:

| Holder | Taken by |
| --- | --- |
| `HISTORY`, `LATEST` | `HistoryStore.add`, the topic index's latest value |
| `PINNED` | a selected history entry (`Selection.pin`) |
| `ADMISSION` | `MemoryGovernor.admit`, released by the state owner once index and history hold the record |
| `DRAFT` | a publish draft that keeps the original bytes (through `MemoryGovernor.hold`) |
| `FORMATTED` | the viewer's formatted copy (through `MemoryGovernor.hold`) (see [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)) |
| `COMPARE` | the comparison base, plus both records, formatted copies and the diff rows of the running Changes-view job (see [Changes view and message diff](../compare/changes-view-and-diff.md)) |
| `EXPORT` | every record in a running export, released when it ends (see [JSON Lines export](../export/json-lines-export.md)) |

## History

`HistoryStore` keeps session-only history in arrival order plus an index per exact topic (`forTopic`, newest first for the UI). `recordsUnder(path)` returns the history of a topic and everything below it, oldest first, for subtree exports. History is bounded by count (`historyMaxCount`, 100,000 across all topics of the workspace) and by the application-wide history envelope (every entry reserves one slot, so all workspaces together keep at most 100,000 entries); exceeding either removes this workspace's oldest entry, pinned or not. Every removal — by count cap or by memory pressure — increments `evicted`, which feeds "Evicted N" in the status strip. Eviction never changes message counters in the tree. Clear workspace and an environment switch clear history and reset `evicted`.

## Admission: the memory governor

For each record the state owner applies to a tracked topic, `MemoryGovernor.admit` makes room for the payload and its MQTT 5 properties before they are stored:

1. Evict the **oldest unpinned history entry whose payload or properties only history keeps** (so the eviction actually frees bytes). Repeat while over the workspace budget or while the application envelope has less room than needed.
2. If no such entry exists, drop the **least recently active latest payload** in the tree: the node keeps its metadata and shows "not kept" as preview; counted as "Latest payloads dropped".
3. If neither frees enough, **decline** the payload: the record is kept with `payload = null` (metadata, size and a not-retained marker), counted as "Payloads not kept". The properties are then kept if they alone fit, else marked not retained (D24). When the application envelope was the short one, the governor also asks the other workspaces to reclaim (`onPressure` → `WorkspacePressureCoordinator`), asynchronously and without waiting; this delivery is still declined.

What `admit` returns is held as `ADMISSION`, so nothing between admission and storage can take its room. The governor only ever evicts its own workspace's data. Two more entry points use the same eviction order:

- `hold(identity, bytes, holder)` makes room for and holds a user-facing copy (draft original, formatted view, comparison), refusing when it does not fit; callers then show a "not enough memory" message instead of failing.
- `reclaim(bytes)` frees up to that many bytes of unprotected data on request of another workspace; it runs on this workspace's owner thread.

A payload larger than the whole budget is declined immediately. Separately, the ingress queue declines payloads above `maxPayloadBytes` (25 MiB) at the callback. A declined payload is never truncated, so it can never be republished or exported as if complete. Deliveries to untracked topics (topology limit reached) skip admission entirely.

## Pinning and the comparison base

Selecting a history entry pins it: `Selection` takes a `PINNED` ledger hold and marks the entry pinned in history, so memory-pressure eviction skips it and the payload survives until Back to latest, another selection, or a reset. The pane shows how many newer messages arrived since the pin.

The Changes view's **base** works the same way with a `COMPARE` hold: `Selection.setBase` holds the record and pins it in history, and `clearBase` (also called on another selection, clear and reset) releases it. Pin and base can be the same record; releasing one does not unpin a record the other still holds. In both cases the count cap can still drop the history entry itself; the held payload stays, which is why a base can outlive its history entry.

## The 4 GB envelope

The spec's ceiling is 4,000,000,000 resident bytes for the whole process, not heap (spec §6). The split adopted in slice 4 (decision D15), set only in `appJvmArgs` in `build.gradle.kts`:

| Part | Bound |
| --- | --- |
| Java heap | `-Xmx2g`, with `-XX:SoftMaxHeapSize=1g` so generational ZGC (`-XX:+UseZGC`) aims to stay near 1 GB and only grows beyond it under pressure (payload budget 512 MiB, ingress queue 128 MiB, topology, history metadata, formatter output up to 16 MB, UI) |
| Direct buffers (Netty, TLS) | `-XX:MaxDirectMemorySize=512m` |
| Native, Compose/Skia, thread stacks, metaspace | remaining headroom; `-XX:TrimNativeHeapInterval=5000` returns freed native memory to the OS on Linux (glibc only, so it is left out when building on Windows) |

`-XX:+ExitOnOutOfMemoryError` makes a heap exhaustion end the process instead of leaving it half-working. ZGC also uncommits heap that stays unused for 5 minutes, so a long-open client gives memory back.

Native memory matters more than it looks. With Compose `Text` per payload row, every visible row held a Skia paragraph with one style span per JSON token, freed only when the GC collected its Java wrapper: hand-scrolling a 25 MB JSON payload raised resident memory to about 2.6 GB (1.4 GB again within 10 s after scrolling stopped, with the soft heap limit and native trim), and the faster off-screen probe reached 7.4 GB. Since iteration 4, `PaintedRowText` builds the paragraph per draw and closes it right after painting; the same probe peaks at about 1.25 GB and stays flat. The JSON folding (D49) and wrap-to-width (D50) runs added later stay in the same range: folding a 14.7 MB formatted payload peaks at 1,345 MB (see [JSON folding and wrap to width](../payload/json-folding-and-wrap.md)). Measured runs are in `docs/evidence/memory.md`; resident memory is read with OSHI once per second on a background thread, never on the state-owner thread (see [Diagnostics and logging](../operations/diagnostics-and-logging.md)).

## Tests

`PayloadLedgerTest` (shared counting, sole-holder tracking, refusals against the application envelope), `WorkspacePressureCoordinatorTest` (reclaim requests), `HistoryStoreTest` (cap, eviction freeing only history-only payloads, pins, `recordsUnder` prefix rules), `MemoryGovernorTest` (eviction order and decline), `SelectionTest` and `SelectionBaseTest` (pin and base holds), `UiBridgeMemoryTest`, `StateOwnerTest` ("an untracked delivery never costs memory admission") and `OverloadOutcomesTest` (each outcome only moves its own counter). `CompareJobsTest` and `JsonLinesExporterTest` check that `COMPARE` and `EXPORT` holds are all released.

## Related pages

- [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)
- [Shared resource budget](../workspaces/shared-resource-budget.md)
- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
- [Changes view and message diff](../compare/changes-view-and-diff.md)
- [JSON Lines export](../export/json-lines-export.md)
- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
