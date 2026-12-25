---
type: architecture
title: Shared resource budget across workspaces
description: How up to four workspaces stay inside one process memory ceiling — the application-wide AppResourceBudget envelopes for storage, ingress, history, topics, structure and transient work, the two-job heavy-work limiter, and asynchronous cross-workspace reclaim.
tags: [workspaces, memory, budget, d34, concurrency]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-cf2af06ddc7111203975e174
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadJobs.kt
  - id: openwiki-source-ffb2acda79b0ca8c264e08f4
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublishRecall.kt
  - id: openwiki-source-ea56105ab331450dcb795e2e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/IngressQueue.kt
  - id: openwiki-source-f34b00eedc06e12ce3871551
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/PayloadLedger.kt
  - id: openwiki-source-561d75789d0e99c1d25dfd0e
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt
  - id: openwiki-source-3e9c1e819a2bbebff29c158a
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/AppResourceBudget.kt
  - id: openwiki-source-47660a8dbbab4c7c5fa2e692
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspacePressureCoordinator.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Shared resource budget across workspaces

Each workspace has its own ingress queue, payload ledger, history and topic index with the single-workspace limits of `RuntimeLimits`. Opening four of them must not quadruple memory, so D34 (design §3.9) adds one `AppResourceBudget` per application (`AppGraph.resourceBudget`) that every workspace charges in addition to its own limits. A workspace only ever evicts its own data; it can ask the others to give room back, but never takes it.

## The envelopes

`ResourceKind` lists the envelopes; each cap comes from the same `RuntimeLimits` default, so four workspaces together get what one workspace could use:

| Kind | Cap (default) | Charged by |
| --- | --- | --- |
| `STORAGE_BYTES` | payload budget, 512 MiB | `PayloadLedger` on an object's first hold, returned on its last release; `RecallPool` for kept recent-send content |
| `INGRESS_BYTES`, `INGRESS_COUNT` | 128 MiB, 200,000 records | `IngressQueue` per queued record, returned on drain or clear |
| `HISTORY_COUNT` | 100,000 entries | `HistoryStore` per entry |
| `EXACT_TOPICS` | 100,000 topics | `TopicIndex` per new exact topic |
| `STRUCTURE_BYTES` | 64 MiB | `TopicIndex` for the estimated bytes of new nodes |
| `TRANSIENT_BYTES` | 128 MiB | working memory: formatter buffers, diff buffers, payload-file buffers, publisher editor text |

`tryAcquire(kind, amount)` is a nonblocking compare-and-set loop: it succeeds only if the whole amount fits and never blocks a callback or a state-owner thread. `release` returns exactly what was taken and fails loudly if more is released than reserved. `tryReserve` wraps an acquisition in an idempotent `Reservation` (`AutoCloseable`). Because each component reserves before allocating and returns on removal, closing a workspace (`releaseAfterClose` on its jobs, publisher and state owner) brings every counter back to what the remaining workspaces use; `WorkspaceIntentTest` and the `cycles` probe check exactly that.

## What happens when an envelope is full

- **Storage.** `MemoryGovernor` first evicts this workspace's own history and latest payloads, exactly as for its own budget. If the application envelope is still short, it declines the payload (the record keeps its metadata) and asks other workspaces to reclaim. See [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md).
- **Ingress.** The queue drops its *own* oldest records to make room; with an empty own queue, the new record is ingress loss. Another workspace's queue is never touched.
- **History.** The workspace removes its own oldest entry.
- **Topics and structure.** The new topic is untracked (topic limit or topic capacity), as for the per-workspace limit. See [Topic index and tree](../runtime/topic-index-and-tree.md).
- **Transient.** The work is not started and the user sees a "not enough memory right now" message: a raw view instead of the formatted one, a declined comparison, a refused file load, or a draft that is not replaced.

## Heavy work and transient memory

`withHeavyWork` is a semaphore with two permits for the whole application: formatting for the viewer and the Changes diff of every workspace queue for it, so four workspaces never run eight large jobs at once. Waiting is cancellable, and only worker coroutines enter it. The extension `AppResourceBudget?.heavyWork` runs the block directly when there is no budget (tests).

`withTransient(bytes) { … }` reserves transient bytes around a block and releases them however it ends; it returns null without running the block when the envelope is short. Formatting reserves four times the payload (at most the formatting budget), a diff four times both sides. The formatted copy kept for the viewer is held in the storage envelope through the payload ledger, together with the JSON block arrays recorded for folding (D49); when the blocks don't fit, the text is shown without folding (see [JSON folding and wrap to width](../payload/json-folding-and-wrap.md)). `PayloadFiles` and `EditorReservation` resize their own transient reservation step by step as buffers grow or the draft changes.

## Reclaim between workspaces

`WorkspacePressureCoordinator` keeps one conflated request channel per registered workspace. Each state owner registers when it starts, with its own thread as dispatcher, and unregisters on close. `requestReclaim(requester, bytes)` offers the request (capped at 25 MiB) to the *other* workspaces in rotation, taking the first that accepts; the target's `MemoryGovernor.reclaim` then frees up to that many bytes of its unprotected history and latest payloads on its own thread. Nothing waits for the result: the delivery that triggered the request has already been declined, and later deliveries benefit from the freed room.

## Measured

On Windows (2026-12-05, `docs/evidence/2026-12-05-workspaces/`): four tabs receiving 2,000 deliveries/s in total, or one tab with a 20,000-message retained burst and three with normal traffic, lost nothing and peaked at 1.52 GB RSS; four workspaces each holding a 25 MB message, with pins, original drafts, exports and comparisons, peaked at 1.39 GB; 300 close/reopen cycles left every envelope at zero.

## Tests

- `AppResourceBudgetTest`: independent caps per kind; a cancelled waiter and worker return transient space and leave both heavy-work permits.
- `WorkspacePressureCoordinatorTest`: requests rotate over the other owners and skip closed ones.
- `PayloadLedgerTest`, `IngressQueueTest`, `MemoryGovernorTest`: refusals, own-queue displacement and reclaim requests at a full application envelope.
- `WorkspaceIntentTest`, `WorkspaceRuntimeTest`: closing a workspace returns its storage, topics and transient reservations.

## Related pages

- [Workspaces and tabs](workspace-runtime-and-tabs.md)
- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
- [Ingress, state owner and UI bridge](../runtime/ingress-state-owner-ui-bridge.md)
- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
