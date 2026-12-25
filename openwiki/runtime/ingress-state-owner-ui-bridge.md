---
type: subsystem
title: Ingress, state owner and UI bridge
description: The hot path from MQTT callback to screen — the non-blocking bounded IngressQueue that drops oldest records, the single-threaded StateOwner that drains in batches and serializes UI commands, the UiBridge that builds a full revision every flush interval, and the four distinct overload outcomes.
tags: [runtime, ingress, state-owner, ui-bridge, overload, threading]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-ea56105ab331450dcb795e2e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/IngressQueue.kt
  - id: openwiki-source-561d75789d0e99c1d25dfd0e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt
  - id: openwiki-source-b86f451544d764b172bb63e2
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt
  - id: openwiki-source-33f81815efe8810697e4b8e6
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-730592baeea6cffb67f13815
    resource: repo://src/test/kotlin/app/mqttdiscover/runtime/OverloadOutcomesTest.kt
  - id: openwiki-source-ec06e37d4904f3215b35ef66
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/status/OverloadUiTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Ingress, state owner and UI bridge

This is the hot path of the app (spec §6, §15). Since D34 every open workspace has its own ingress queue, state owner (thread `state-owner-<workspace>`) and UI bridge; they share only the application-wide envelopes (see [Shared resource budget](../workspaces/shared-resource-budget.md)). Its goals: callbacks never block, all mutable runtime state has one owner, and the display is never more than about one second behind, however hard traffic arrives.

## Ingress queue

`IngressQueue.offer` is the only thing the MQTT callback does with a record (after the generation check and the callback-rate count):

- A payload larger than `maxPayloadBytes` (25 MiB) is replaced by `payload = null` and counted as rejected; metadata still flows.
- Under a lock, a single record larger than the whole byte bound (for example megabytes of user properties) never enters the queue and counts as loss. Otherwise, while adding it would exceed `ingressMaxCount` (200,000) or `ingressMaxBytes` (128 MiB; the size estimate is `RecordFootprint.retainedBytes`, which includes MQTT 5 properties, D24), the **oldest** records are removed and counted as ingress loss (count and bytes). This keeps recent traffic (spec §6 proposed overload behavior). A dropped record from an earlier generation is not counted, since it would be discarded on drain anyway.
- Each queued record also reserves one slot and its bytes from the application's ingress envelopes. When those are full, the queue displaces **its own** oldest records, never another workspace's; if its own queue is empty, the new record counts as loss. Draining and clearing return the reservations.
- The first loss of a workspace records `lossSince`.
- A conflated channel wakes the state owner; `offer` never waits.

`IngressCounters` exposes queue gauges and totals; `resetTotals` (Clear workspace, environment switch) restarts loss, rejection and `lossSince` but not the live queue gauges.

## State owner

`StateOwner` runs one coroutine on a single-threaded context that the caller creates and closes: `WorkspaceRuntime` builds it with `stateOwnerThread("state-owner-<id>")` (one named daemon thread on a scheduled pool, like `newSingleThreadContext` but without its delicate-API opt-in), and tests pass their own, so no state-owner thread is left behind. It registers with the `WorkspacePressureCoordinator`, so reclaim requests from other workspaces run on this same thread. It waits until the queue is non-empty, then drains up to 2,000 records per batch, applies them, and yields between batches so `withState` readers and the UI tick are never starved. For each record:

1. Records of an old generation are ignored.
2. Topology admission comes first: only if the topic is tracked (or would be) does the memory governor admit the payload, so an untracked delivery can never evict useful history (see [History, payload ledger and memory governor](history-ledger-memory-governor.md)).
3. `TopicIndex.apply` updates the exact topic and its ancestors (see [Topic index and tree](topic-index-and-tree.md)); tracked records go into history and the selection. The governor's `ADMISSION` hold is released afterwards.
4. `processedCount` increases and `CALLBACK_TO_PROCESSED` latency is recorded.

UI commands (`setExpanded`, `collapseAll`, `setTopicQuery`, `select`, `pin`, `followLatest`, `setBase`, `clearBase`, `clearWorkspace`, `resetFor(generation)`) are posted onto the same context, so they are serialized with message processing. Clear workspace also empties the ingress queue; `resetFor` adopts the new generation, so old records still queued are discarded as they drain. Clearing state also clears the topic search query. When the workspace closes, `releaseAfterClose` unregisters from the pressure coordinator, empties the queue and clears all state on the owner thread, returning every reservation before the thread is closed.

## UI bridge

`UiBridge` ticks every `flushIntervalMs` (250 ms, at most 1,000 ms), independently of arrivals — there is no debounce, so continuous traffic cannot postpone a flush. Each tick builds a full `UiRevision` on the state-owner thread:

- the visible rows (expanded paths only, or, while a topic search is active, the matching topics with their ancestors and the match count; a `RowSummary` is rebuilt only for dirty nodes or rows whose expansion changed, otherwise the cached row is reused),
- totals, `inventoryComplete`, whether the last rejection was the structural byte budget (`topicCapacityReached`), the selection snapshot (including the comparison base and `compareRevision` for the Changes view),
- `StatusCounters`: smoothed receive rate, processed, queue, loss, rejected, untracked, history count/bytes/oldest, evicted, latest dropped, resident memory (the whole app: the shared `ProcessMemorySampler`'s latest reading, which is read by its own background loop and never on this thread), display lag, and `countsIncompleteSince`.

Because every revision is a complete snapshot, a revision the UI skips loses nothing, and a stale revision can never land last (builds are serialized on the owner thread). `refresh()` triggers an extra build after a user action such as expand or clear. The UI reports when a revision was displayed (`reportDisplayed`), which records `HANDOFF_TO_DISPLAY` and updates the display lag (see [Diagnostics and logging](../operations/diagnostics-and-logging.md)).

## Overload outcomes

Spec §9 requires four distinct visible outcomes. Each moves only its own counter (`OverloadOutcomesTest`) and shows only its own text (`OverloadUiTest`):

| Condition | Counter | Visible as |
| --- | --- | --- |
| Ingress loss | `ingressLoss`, `countsIncompleteSince` | Status "Ingress loss N" (amber) and tree header "Counts incomplete since HH:MM:SS: N messages were dropped before processing." ("1 message was" for one) |
| Payload rejected (size or memory) | `payloadsRejected` (queue and governor combined) | Status "Payloads not kept N"; preview "not kept" |
| History eviction | `evicted` | Status "Evicted N" (normal, not a warning) |
| Topology limit | `untrackedDeliveries`, `inventoryComplete = false` | Tree header "Topic limit reached: N deliveries to new topics are not shown.", or "Topic capacity reached: …" when the 64 MiB structural budget (D25) was hit rather than the 100,000-topic cap |

After an ingress loss the counters represent processed deliveries only; the marker says so until Clear workspace or an environment switch resets it (spec §6). The marker copy and the topology policy are provisional pending user confirmation (master decision log O3).

## Measured behavior

On the development machine (2026-11-04): 500 msg/s normal traffic with zero loss, callback→processed p95 1 ms, processed→handoff p95 251 ms (the flush interval), handoff→display p95 ~52 ms; a 20,000-topic retained burst arrived at up to 11,476 callbacks/s with zero loss. With four workspaces in one app (Windows, 2026-12-05) both four-tab scenarios lost nothing, with handoff p95 around 250–265 ms and display p95 under 60 ms, at 1.52 GB peak RSS. Full runs are in `docs/evidence/`.

## Related pages

- [Topic index and tree](topic-index-and-tree.md)
- [History, payload ledger and memory governor](history-ledger-memory-governor.md)
- [Shared resource budget](../workspaces/shared-resource-budget.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
