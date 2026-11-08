# Review remediation design

**Status:** Approved 2026-11-08. Proposals A–D accepted as written (master decisions D24–D27).

**Intent:** Address all nine findings from the 2026-11-07 code review and the repeatable PFX integration failure, then establish fresh release evidence. Review baseline: `0fb12917fd946c3db2c4ed9e9d96d5afa6264f74`.

**Evidence:** [Review](../../evidence/code-review-2026-11-07.md). Baseline: 347 unit/UI tests passed, formatting/detekt passed on retry; full broker suite 31/32 passed, with the PFX walkthrough failing again in isolation. These are historical baseline results, not evidence for future fixes.

## Approach and scope

Recommended: targeted corrections to the existing single-state-owner architecture, delivered as independently testable tasks. The memory fixes share ledger/admission interfaces and need an ordered integration pass. Keep Jackson, HiveMQ, Compose and manual AppGraph wiring. A wholesale runtime rewrite adds migration risk without being needed to reproduce or correct these findings. Fixing only the four P1 issues would leave known incorrect behavior and the PFX gate open, so this plan covers all nine.

The user requested a plan addressing the review. The technical approach and the proposals below are the planner's recommendations, not decisions already agreed with the user. Optional diff/export, new packaging formats, signing and release publication remain outside remediation; existing release decisions stay visible.

## Existing requirements to restore

- Parsing and validation run off the UI thread, are cancellable, and do not pretty-print merely to recognize JSON. Original bytes remain unchanged.
- The configured edit limit is 1,000,000 UTF-8 bytes. Oversized incoming copies remain read-only and byte-exact.
- Ingress is bounded by 134,217,728 bytes and 200,000 records. Shared message storage starts at 536,870,912 bytes. Account supported MQTT properties, retained references and transient representations.
- Exact topic count is capped at 100,000; structural ancestors do not grant permission to exceed it. Counters and overload markers remain truthful.
- Publish destination and connection security reflect the established connection until edits are actually applied.
- Subscription removal/edit reports broker refusal and effective state; saved changes promised for reconnect actually apply then.
- Packaging preserves the user's source edits on success, failure and interruption.
- A passing PFX path must establish a real mTLS connection after a wrong-password retry; no weakening TLS verification or skipping tests.

## Proposals requiring user approval

These are local gates: they block only the dependent tasks. They do not resolve O1/O2/O3, D14 or other previously open decisions by implication. Record accepted choices in the master decision log in the same commit as the corresponding spec change.

### A. Storage pressure on MQTT properties

Proposal: include immutable supported properties in the existing 512 MiB shared message-storage budget, rather than add another unbounded store. Count shared identities once across history/latest/pinned/source-draft references; conservatively account independent edited/encoded copies. Include properties and envelope overhead in ingress estimates. A single envelope exceeding the ingress byte cap is dropped with the existing ingress-loss accounting, rather than left over the cap.

When pressure can be relieved, evict unpinned history and releasable latest content using the established order. Payload-only eviction must not be credited with freeing property bytes still referenced elsewhere. If the full new record cannot fit, retain the minimal topic/time/QoS/size/outcome metadata, with explicit payload/property retention states. Preserve full property values whenever admitted. Never silently truncate a User Property or Correlation Data field, confuse unavailable MQTT 5 properties with MQTT 3.1.1, or allow Copy to publisher to create a silently incomplete replay.

Proposed UI: inspector notice “MQTT 5 properties were not retained because of the memory limit.” Disable Copy to publisher for an incomplete source record, with an explanation. Body-only copying is not introduced. This needs a small mockup update, user agreement, then spec change before code. Exact state names and copy can be revised at that gate.

### B. Structural topic capacity

Proposal: add a configurable 64 MiB structural topology budget alongside the exact-topic cap. Preflight missing nodes and accumulated path storage using overflow-safe conservative byte estimates before allocating or mutating the tree. Account node/map overhead and UTF-16 path/segment bytes conservatively; validate the estimator against measurements. A deep topic that cannot fit is untracked, with no partial nodes, history insertion or payload admission. Existing tracked topics continue updating. Clear/environment reset releases the structural accounting.

This is a resource admission policy, not a new MQTT syntax/depth restriction. Keep the current no-pruning policy provisionally; do not silently settle O3. Proposed marker “Topic capacity reached: N deliveries to new topics are not shown.” distinguishes capacity from exact-topic count in the explanatory details. User agreement, mockup, spec and decision-log entry are required before implementation. The proposed 64 MiB value must be validated under the existing normal/cardinality fixtures and adjusted with approval if it rejects the agreed workload.

### C. Editor limit feedback

Proposal: reject an edit/paste that would exceed 1,000,000 encoded UTF-8 bytes, preserving the previous valid draft and showing “Payload editing is limited to 1,000,000 UTF-8 bytes.” Do not truncate a multibyte character or accept the oversized Compose editor buffer. A copied oversized source remains the existing read-only Original draft. Rejected edits do not publish or alter the draft revision. Agree the message in mockup/spec before code.

### D. Failed subscription edit

Proposal: unsubscribe first; if it is refused, preserve the old effective filter and surface the failure, and do not subscribe the replacement. If unsubscribe succeeds and the new subscribe fails, show the replacement's failed state (the existing intended partial-failure behavior). A failed remove remains visible with its effective subscription status and reason; its traffic still matches active subscriptions. Never label a still-effective filter as simply unsubscribed. Agree the row presentation in mockup/spec before code if existing visuals cannot express it accurately.

## Implementation boundaries

- JSON: one token-only validator shares the formatter's parser constraints and validates a single complete root value. Unsupported parser limits keep their existing semantics; malformed/trailing input does not become valid. The publisher controller owns cancellable copy work, captures its target, and rejects obsolete results after target/selection changes.
- Memory: queue estimation and retained accounting use a shared footprint definition. Preserve identity sharing and release on every holder transition, clear, generation reset and draft replacement. This affects properties, not just Correlation Data's byte array. No cached serialization of entire metadata solely for accounting.
- Topology: use one admission predicate for new exact topics, including promotion of structural ancestors. Topology rejection precedes memory eviction so an untracked message cannot evict useful history.
- Live connection display: publish an immutable endpoint/security snapshot from the manager. Do not read edited profile fields to describe an established connection. Runtime secrets stay out of it.
- Saved subscriptions: remember changed saved defaults as pending for the active profile. Apply before explicit reconnect; strip-only changes survive reconnect when saved defaults have not changed. Automatic recovery resends the current effective desired list. Switching away/back loads that profile's saved defaults as today.
- Packaging: preserve the exact pre-run PKGBUILD contents instead of restoring the entire file from HEAD. Serialize access to its temporary rewrite and refuse concurrent invocations rather than overwrite another edit. Test with disposable repositories and a fake makepkg.
- PFX: identify the stalled boundary using safe stage observations and a direct positive control. Fix only a reproduced cause. If a JDK/client limitation or spec contradiction is found, stop that task and ask per repository rules.

## Acceptance and release scope

Every code task starts with a failing regression and ends with focused checks, full `test`, `check` before commit, and integration tests for broker/connection/logging/ingress changes. One branch for remediation, one conventional commit per task; no push or merge without instruction. Use the managed worktree and preserve the original checkout's concurrent mksquashfs change.

After integration: all nine regressions pass, the full broker suite passes without unexplained failures, and bounded property/deep-topic probes show no budget overshoot or partial tree mutation. Run packaged burst, adversarial metadata/depth cases and large-viewer/cancellation checks with measured RSS; append evidence, never rewrite past runs. Windows builds and GUI acceptance require the user's Windows machine. Existing O1/O2/O3, D14 and manual release checks remain explicit blockers until independently resolved.

## Decisions left to the implementer

Use existing Kotlin/Compose conventions, focused helper files and constructor injection; choose internal cache layout and test fixture factoring. Do not change pinned budgets, user-facing copy, topology/retention policy, unsupported-JSON semantics, TLS verification or broker behavior without the appropriate gate.
