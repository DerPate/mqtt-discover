---
type: architecture
title: Ingress, state owner and UI bridge
description: The receive path from MQTT callback to screen — the bounded drop-oldest ingress queue with loss accounting, the single-threaded state owner that drains it in batches, the periodic UI bridge that publishes full-snapshot revisions, and how overload outcomes (ingress loss, rejection, eviction, topology limit) stay distinct and visible.
tags: [runtime, ingress, state-owner, ui-bridge, overload, latency]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-343501798e4ab168f9ba2f29
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/IngressQueue.kt
  - id: openwiki-source-61c8f349cb3a3528dec5cc46
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/StateOwner.kt
  - id: openwiki-source-cc242a05b3a138a87e76487b
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/UiBridge.kt
  - id: openwiki-source-136fbe00501643b084e0177d
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/tree/TreePane.kt
  - id: openwiki-source-5f68f25a6d6b5bdea4dcdd0b
    resource: repo://src/test/kotlin/app/mqttexplorer/runtime/OverloadOutcomesTest.kt
  - id: openwiki-source-b82b78fa4da0f92e75cc9052
    resource: repo://src/test/kotlin/app/mqttexplorer/ui/status/OverloadUiTest.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Ingress, state owner and UI bridge

This is the hot path of the app (spec §6, §15). Its goals: callbacks never block, all mutable runtime state has one owner, and the display is never more than about one second behind, however hard traffic arrives.

## Ingress queue

`IngressQueue.offer` is the only thing the MQTT callback does with a record (after the generation check and the callback-rate count):

- A payload larger than `maxPayloadBytes` (25 MiB) is replaced by `payload = null` and counted as rejected; metadata still flows.
- The record is appended under a lock. While the queue exceeds `ingressMaxCount` (200,000) or `ingressMaxBytes` (128 MiB; size estimate = payload + 2 × topic length + 128), the **oldest** records are removed and counted as ingress loss (count and bytes). This keeps recent traffic (spec §6 proposed overload behavior).
- The first loss of a workspace records `lossSince`.
- A conflated channel wakes the state owner; `offer` never waits.

`IngressCounters` exposes queue gauges and totals; `resetTotals` (Clear workspace, environment switch) restarts loss, rejection and `lossSince` but not the live queue gauges.

## State owner

`StateOwner` runs one coroutine on its single-threaded context. It waits until the queue is non-empty, then drains up to 2,000 records per batch, applies them, and yields between batches so `withState` readers and the UI tick are never starved. For each record:

1. Records of an old generation are ignored.
2. If the topic is tracked (or would be), the memory governor admits the payload (see [History, payload ledger and memory governor](history-ledger-memory-governor.md)).
3. `TopicIndex.apply` updates the exact topic and its ancestors (see [Topic index and tree](topic-index-and-tree.md)); tracked records go into history and the selection.
4. `processedCount` increases and `CALLBACK_TO_PROCESSED` latency is recorded.

UI commands (`setExpanded`, `collapseAll`, `select`, `pin`, `followLatest`, `clearWorkspace`, `resetFor(generation)`) are posted onto the same context, so they are serialized with message processing. Clear workspace also empties the ingress queue; `resetFor` adopts the new generation, so old records still queued are discarded as they drain.

## UI bridge

`UiBridge` ticks every `flushIntervalMs` (250 ms, at most 1,000 ms), independently of arrivals — there is no debounce, so continuous traffic cannot postpone a flush. Each tick builds a full `UiRevision` on the state-owner thread:

- the visible rows (expanded paths only; a `RowSummary` is rebuilt only for dirty nodes or rows whose expansion changed, otherwise the cached row is reused),
- totals, `inventoryComplete`, the selection snapshot,
- `StatusCounters`: smoothed receive rate, processed, queue, loss, rejected, untracked, history count/bytes/oldest, evicted, latest dropped, resident memory, display lag, and `countsIncompleteSince`.

Because every revision is a complete snapshot, a revision the UI skips loses nothing, and a stale revision can never land last (builds are serialized on the owner thread). `refresh()` triggers an extra build after a user action such as expand or clear. The UI reports when a revision was displayed (`reportDisplayed`), which records `HANDOFF_TO_DISPLAY` and updates the display lag (see [Diagnostics and logging](../operations/diagnostics-and-logging.md)).

## Overload outcomes

Spec §9 requires four distinct visible outcomes. Each moves only its own counter (`OverloadOutcomesTest`) and shows only its own text (`OverloadUiTest`):

| Condition | Counter | Visible as |
| --- | --- | --- |
| Ingress loss | `ingressLoss`, `countsIncompleteSince` | Status "Ingress loss N" (amber) and tree header "Counts incomplete since HH:MM:SS: N messages were dropped before processing." |
| Payload rejected (size or memory) | `payloadsRejected` | Status "Payloads not kept N"; preview "not kept" |
| History eviction | `evicted` | Status "Evicted N" (normal, not a warning) |
| Topology limit | `untrackedDeliveries`, `inventoryComplete = false` | Tree header "Topic limit reached: N deliveries to new topics are not shown." |

After an ingress loss the counters represent processed deliveries only; the marker says so until Clear workspace or an environment switch resets it (spec §6). The marker copy and the topology policy are provisional pending user confirmation (master decision log O3).

## Measured behavior

On the development machine (2026-11-04): 500 msg/s normal traffic with zero loss, callback→processed p95 1 ms, processed→handoff p95 251 ms (the flush interval), handoff→display p95 ~52 ms; a 20,000-topic retained burst arrived at up to 11,476 callbacks/s with zero loss. Full runs are in `docs/evidence/`.

## Related pages

- [Topic index and tree](topic-index-and-tree.md)
- [History, payload ledger and memory governor](history-ledger-memory-governor.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
