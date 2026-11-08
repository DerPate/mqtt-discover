# Review Remediation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. This is a draft for review; do not begin implementation until the user approves the design and chooses execution.

**Goal:** Resolve all nine findings from the 2026-11-07 code review and the repeatable PFX integration failure, with regression coverage and fresh release evidence.

**Architecture:** Preserve the single state owner, immutable message records, manual AppGraph wiring and generation isolation. Correct the current admission/retention contracts and publisher/subscription boundaries in small commits. Related memory tasks are ordered so downstream work uses one shared footprint definition.

**Tech Stack:** Kotlin/JDK 25, Compose Desktop, kotlinx.coroutines, Jackson streaming, HiveMQ client 1.4.1, JUnit/Testcontainers, Gradle/Spotless/detekt, POSIX Arch packaging script.

**Spec:** [Remediation design](../specs/2026-11-07-review-remediation-design.md), [product specification](../../../mqtt-discover-design-spec.md), [master decisions](2026-11-03-mqtt-discover-master.md), [review evidence](../../evidence/code-review-2026-11-07.md).

## Global Constraints

- Draft proposals A–D in the design are user decisions. Approval of a task's required policy/copy precedes its mockup/spec/code changes. Keep other tasks moving while a local gate is open.
- Existing defaults: payload maximum 26,214,400 bytes; edit limit 1,000,000 bytes; formatted output 16,000,000 bytes; shared storage 536,870,912 bytes; ingress 134,217,728 bytes/200,000 records; history 100,000 records; exact topics 100,000; flush 250 ms, at most 1,000 ms.
- New proposed structural budget 67,108,864 bytes is not adopted until gate B. No silent pruning or resolution of O3.
- MQTT callbacks only offer to ingress; topic/history/ledger mutations and snapshots stay on the state-owner thread. No secrets or property values in logs.
- Keep immutable original bytes, supported property order/duplicates and exact Correlation Data. No incomplete source record may silently become a complete publish draft.
- Use test-first code changes: observe the intended failure, implement minimally, rerun. Do not grow the detekt baseline or weaken timeouts/expectations to mask a defect.
- Before each task commit: full `./gradlew test` and `./gradlew check`. Broker/connection/logging/ingress changes also require `./gradlew integrationTest`. Use focused checks during development; count final XML results and preserve complete failures.
- One `codex/` branch for this remediation effort, one conventional commit per task. This managed planning worktree starts detached; create the branch through the app before implementing. No push/merge is authorized.
- Original checkout has an unrelated mksquashfs `-mem 256M` edit. Do not copy, revert or commit it as part of these fixes.
- No desktop automation; native GUI checks are the user's. Isolate configuration/state for probes; do not touch real user files. Windows packaging/runtime evidence must come from Windows.
- Evidence is append-only. Historical 347 unit passes and 31/32 broker passes do not establish completion of the remediation.

## Review Focus

1. Property-only messages with empty/rejected bodies must still consume ingress and retained capacity; metadata eviction must not corrupt a pinned/draft source (Tasks 4–5).
2. A new exact topic that is already a structural ancestor, or a deep topic rejected halfway through preflight, must not mutate state or evict existing useful content (Tasks 2 and 6).
3. A copy/validation job superseded by edits, clear, reconnect or profile switch must not replace the new draft or alter its destination (Tasks 3 and 7).
4. A broker refusing removal while traffic continues, including delayed replies from an old connection, must remain accurately represented (Task 8).
5. A multibyte paste at the edit boundary and a packaging failure with dirty source edits must preserve the prior valid user content exactly (Tasks 10–11).

## Coverage and ordering

| Review item | Task | Prerequisite |
| --- | --- | --- |
| PFX timeout (repeatable verification failure) | 1 | Reproduce and locate cause; stop on library/spec limitation |
| R4 ancestor promotion bypass | 2 | Existing policy; no new capacity decision |
| R1 JSON amplification/UI work | 3 | Existing JSON/parser semantics |
| R2 property accounting | 4–5 | Gate A before retention fallback/UI changes |
| R3 structural allocation | 6 | Task 2 and gate B |
| R5 misleading live destination | 7 | Existing connection display contract |
| R6 hidden unsubscribe refusal | 8 | Gate D if presentation needs new copy/state |
| R7 edited defaults ignored on reconnect | 9 | Task 8 state invariants |
| R8 oversized editable paste | 10 | Gate C |
| R9 packaging destroys edits | 11 | Independent; may be brought forward |
| Final acceptance and remaining release work | 12 | All remediation tasks |

Task order is risk/dependency order, not permission to ignore independent work: PFX diagnosis may continue alongside memory fixes; a policy gate blocks only its dependents. Keep each task independently reviewable. Use one coordinated plan because ledger/admission and profile/subscription interfaces overlap; do not split their contracts across competing plans.

## Files and responsibilities

Paths in task lists are repository-relative. Prefix `K/` means `src/main/kotlin/app/mqttdiscover/`; `T/` means `src/test/kotlin/app/mqttdiscover/`.

| Area | Existing files | New focused files |
| --- | --- | --- |
| PFX diagnosis | `K/mqtt/ConnectionManager.kt`, `K/tls/TlsMaterialLoader.kt`, `T/AppGraphIT.kt`, `T/mqtt/HiveMqConnectionIT.kt` | Evidence section; only add a production helper after root cause |
| JSON/copy | `K/payload/JsonStreamFormatter.kt`, `K/publisher/DraftFactory.kt`, `DraftValidator.kt`, `K/ui/publish/PublisherController.kt` | `K/payload/JsonValidation.kt`, `T/payload/JsonValidationTest.kt` |
| Accounting | `K/runtime/IngressQueue.kt`, `PayloadLedger.kt`, `MemoryGovernor.kt`, `HistoryStore.kt`, `Selection.kt`, `TopicIndex.kt`, `StateOwner.kt`, `K/core/MessageRecord.kt`, publisher/inspector consumers | `K/runtime/RecordFootprint.kt`, `T/runtime/RecordFootprintTest.kt`, `T/runtime/MetadataRetentionTest.kt` |
| Structural capacity | `K/core/RuntimeLimits.kt`, `K/runtime/TopicIndex.kt`, `TopicNode.kt`, `StateOwner.kt`, `UiBridge.kt`, `K/ui/tree/TreePane.kt` | `T/runtime/TopologyCapacityTest.kt` |
| Live profile state | `K/mqtt/ConnectionState.kt`, `ConnectionManager.kt`, `K/ui/App.kt`, `K/ui/connection/ConnectionBar.kt` | `K/mqtt/LiveConnectionInfo.kt`, `K/ui/ProfileSessionController.kt`, corresponding tests |
| Subscriptions/editor | `K/mqtt/SubscriptionManager.kt`, `SubscriptionState.kt`, `K/ui/subscriptions/SubscriptionStrip.kt`, `K/ui/publish/PublishPane.kt`, `PublisherController.kt` | Extend current tests/fake broker |
| Packaging/docs | `package-arch.sh`, mockup/spec/master/evidence | `T/packaging/PackageArchScriptTest.kt`, remediation evidence document |

---

### Task 1: Diagnose and resolve the PFX integration failure

**Files:** `T/AppGraphIT.kt`, `T/mqtt/HiveMqConnectionIT.kt`, `T/tls/TlsMaterialLoaderTest.kt`; modify only the production file proved responsible; create `docs/evidence/review-remediation.md`.

**Interfaces:** Preserve the real connect → prompt → wrong password → retry → Connected flow, `ConnectionManager.provideSecret(...)`, and TLS trust/hostname verification.

- [ ] Reproduce: `./gradlew integrationTest --tests '*AppGraphIT*' --rerun-tasks`; preserve full output/XML, OS/JDK/client/container versions and elapsed boundaries. Expected baseline: timeout at `AppGraphIT.kt:60`, after the correct password.
- [ ] Locate the boundary with safe stage observations: TLS load start/end, factory creation, connect-future completion and state application; use no passwords, key material, payloads or property values. Compare a direct correct-PFX connect, wrong-then-correct PFX, and PEM control against the same broker fixture.
- [ ] Once a cause is reproduced, add the smallest regression for it (or use the existing failing test where sufficient). Observe its intended failure; implement only that correction. A timing-only correction requires measured stage duration and a documented reason. No blanket timeout increase or skipped test.
- [ ] Verify the focused path, wrong-password rejection, hostname/untrusted-broker rejection and full broker suite. If failure no longer reproduces, record that result and keep the gate unresolved until explained; no speculative fix. Stop and ask if a library limitation/spec contradiction is found.
- [ ] Run full test/check, append evidence and commit the proven fix as `fix(tls): ...`. If investigation changes no code, commit its evidence separately as the task's `docs:` outcome and leave the unresolved gate explicit.

### Task 2: Unify exact-topic admission before memory eviction

**Files:** `K/runtime/TopicIndex.kt`, `StateOwner.kt`; `T/runtime/TopicIndexTest.kt`, `StateOwnerTest.kt`.

**Interfaces:** Keep `TopicIndex.wouldTrack(topic: String): Boolean` and `apply(record: MessageRecord): ApplyResult`; both must use the same exact-topic admission criterion. Existing tracked nodes remain updateable.

- [ ] Add `structural ancestor cannot become exact at the topic cap`: limits topology=1; apply `a/b` then `a`; assert first NEW_TOPIC, second UNTRACKED, exact=1 and untracked=1. Also test an admitted ancestor below the cap and updates to `a/b` at capacity.
- [ ] Add owner-level `untracked ancestor does not evict history or exceed payload budget`: 10-byte storage, two 10-byte records; assert no second history entry, no eviction, used bytes ≤10 and counters reflect untracked delivery.
- [ ] Run `./gradlew test --tests '*TopicIndexTest*' --tests '*StateOwnerTest*'`; expect the new ancestor cases to fail on baseline.
- [ ] Share admission logic in apply/wouldTrack; keep rejection ahead of `MemoryGovernor.admit`. Preserve clear/generation-reset behavior.
- [ ] Rerun focused cases, full test/check and commit `fix(runtime): enforce exact-topic admission for ancestors`.

### Task 3: Token-only JSON validation and cancellable publisher copying

**Files:** new `K/payload/JsonValidation.kt`, `T/payload/JsonValidationTest.kt`; modify formatter/factory/validator/controller and their existing tests.

**Interfaces:** Introduce `JsonValidation.validate(src: ByteSource, isActive: () -> Boolean): JsonValidationResult` with Valid, Invalid, Unsupported and Cancelled outcomes. Share parser constraints with the formatter. Preserve existing Unsupported semantics; only format when a formatted view is requested. Keep `DraftFactory.copyFrom` a pure worker operation; `PublisherController.copyFrom(record)` schedules it and owns cancellation.

- [ ] Add validator cases for one complete root value, duplicate keys, invalid/trailing input, number/nesting limits, empty input handled by the existing draft rule, and cancellation. Use 999 nested arrays with 20,000 zeros (41,997 source bytes) as the amplification regression; assert successful validation without a Formatted representation/output buffer.
- [ ] Add controller tests using a controlled dispatcher: copy does not run inline; later copy/edit/clear/target change invalidates the queued result; target identity is captured before work. No stale source crosses an environment change. Preserve zero bytes, binary Original, >1 MB Original and property ordering/correlation bytes.
- [ ] Run focused validator, factory, validator and controller tests; observe failures for the new contract on baseline.
- [ ] Replace recognition via pretty-printing with token-only validation. Move copy work to bounded compute workers, cancel obsolete jobs and check request/target identity before applying. Propagate cancellation through parsing and do not turn it into a TEXT classification.
- [ ] Run focused/full test/check; repeat the bounded nested-JSON probe under a small fixed heap, recording duration/RSS without a flaky wall-clock unit assertion. Commit `fix(publisher): validate JSON without formatting output`.

### Task 4: Establish complete footprint and identity accounting

**Files:** create `K/runtime/RecordFootprint.kt`, `T/runtime/RecordFootprintTest.kt`; modify `PayloadLedger.kt`, `IngressQueue.kt`, related tests. Gate A approves expanding existing storage accounting; fallback behavior is Task 5.

**Interfaces:** `RecordFootprint.propertiesBytes(properties: PublishProperties?): Long` and `retainedBytes(record: MessageRecord): Long` are overflow-safe conservative estimates. Extend ledger metadata retention by identity with `retainMetadata(identity: Any, bytes: Long, holder: Holder)`, `releaseMetadata(identity: Any, holder: Holder)` and releasable-byte queries; preserve existing ByteSource APIs and unique identity counting. Never serialize entire properties to measure them.

- [ ] Test empty payload + 65,535-byte Correlation Data + 65,535-character User Property: estimated retained bytes must cover all content, topic and envelope overhead, unlike the baseline 130 bytes. Include duplicate properties, non-ASCII strings, empty-present values and rejected/null bodies.
- [ ] Test metadata shared by HISTORY/LATEST/PINNED/DRAFT: count once for the shared object, do not release while a holder remains, release on the last holder, and account independent edited representations separately. Test totals/releasable queries with body-only, properties-only and mixed records.
- [ ] Add ingress cases for a properties-heavy empty body and one record larger than the configured byte cap: queue must remain within both limits and report loss accurately, including generation handling.
- [ ] Run focused RecordFootprint/PayloadLedger/IngressQueue tests; observe failures. Implement the shared estimator, identity accounting and strict queue admission. Preserve oversize-payload metadata behavior for otherwise admissible envelopes.
- [ ] Run full test/check and integrationTest (ingress changed); commit `fix(runtime): account for MQTT property storage`.

### Task 5: Enforce retained-property admission across every holder

**Files:** `K/core/MessageRecord.kt`, runtime governor/history/index/selection/owner, publisher/controller, inspector and overload consumers; create `T/runtime/MetadataRetentionTest.kt`; update relevant current tests. Requires gate A mockup/spec approval first.

**Interfaces:** Add explicit property-retention state to a record (NOT_APPLICABLE, RETAINED, NOT_RETAINED); a missing MQTT 5 property set must not masquerade as MQTT 3.1.1. `MemoryGovernor.admit(record)` returns the admitted complete record or an explicit retention marker under the approved policy. All holder transitions use Task 4 accounting. Copy into publisher refuses an incomplete source with the approved explanation.

- [ ] Agree gate A's retention semantics/copy; update mockup, then product spec and master decision log before production code.
- [ ] Add deterministic tiny-budget tests: empty-body/property-only stream, rejected body with retained properties, history eviction, latest release, pinned source, source draft, edited property copies, replacing a draft, clear and generation reset. Assert no storage overshoot and no credit for bytes still held elsewhere.
- [ ] Test one record that cannot fit: correct minimal metadata/counters, explicit unavailable-property state and notice, Copy to publisher disabled, no silent truncation or partial replay. A fully admitted record still round-trips duplicate User Properties and exact Correlation Data.
- [ ] Run focused retention/governor/history/selection/controller/inspector tests; observe the expected missing accounting/marker behavior. Implement admission and releases together so no retention path remains unbounded.
- [ ] Run full test/check and integrationTest. Add a bounded broker properties-only test to `T/publisher/PublishRoundTripIT.kt` and a limited isolated probe; append measured bytes/RSS evidence. Commit `fix(runtime): bound retained metadata under pressure`.

### Task 6: Preflight structural topology allocations

**Files:** RuntimeLimits/TopicIndex/StateOwner/UiBridge/TreePane and capacity tests; mockup/spec/master. Requires Task 2 and gate B.

**Interfaces:** Add `RuntimeLimits.topologyBudgetBytes: Long` with the approved default; expose `TopicIndex.structuralBytes: Long`. Centralize admission through `admission(topic: String): TopicAdmission` (TRACKABLE, EXACT_LIMIT, STRUCTURE_LIMIT); wouldTrack delegates to it. Preflight computes costs without allocating full prefixes and commits all new nodes atomically on the state-owner thread. Keep distinct rejection reasons available to approved UI copy.

- [ ] Agree gate B: structural byte cap/default, conservative estimator and overload presentation; mockup → spec → decision log. Confirm provisional no-pruning behavior is being preserved, not silently ratified.
- [ ] Test 4,095 slash topic with a deliberately small structural budget: reject before partial allocation; root/structural bytes/history unchanged, untracked increments, no payload eviction. Test an accepted deep topic within the budget, existing-topic updates at capacity, shared ancestors, UTF-8 multibyte levels, clear/reset and overflow-safe estimates.
- [ ] Assert the 65,535-byte slash topic is handled safely using preflight with a tiny budget; do not allocate gigabytes in the test. Include 100,000 shallow topics within a suitable explicitly supplied test budget to keep topic cap independent.
- [ ] Run focused topology/owner/overload UI tests; observe failure. Implement preflight/atomic admission and truthful capacity markers.
- [ ] Run full test/check and integrationTest (ingress-to-index behavior). Run normal/cardinality fixtures with the proposed default; record structural accounting and RSS. A default that rejects agreed normal workloads returns to the approval gate. Commit `fix(runtime): bound structural topic allocations`.

### Task 7: Display the live endpoint until reconnect applies profile edits

**Files:** create `K/mqtt/LiveConnectionInfo.kt`; modify ConnectionState/Manager, App, ConnectionBar and their tests; add `T/ui/LiveConnectionDisplayTest.kt`.

**Interfaces:** Immutable `LiveConnectionInfo` contains profile id/name, host, port, protocol, transport and security (no secrets). Manager's Connected state publishes this snapshot from the actual attempt. PublishTarget and connection labels use it while connected; edited profile values are used for the next connect.

- [ ] Test connect to A; edit same profile's host/port/protocol/security to B; both the connection bar and publisher still describe A until reconnect. After reconnect they describe B. Include profile rename and a failed reconnect so a failure never claims B is connected.
- [ ] Add a queued-copy/target-change case from Review Focus 3: copied content never acquires a replacement destination through delayed display updates.
- [ ] Run connection/controller/headless display tests and observe baseline host mismatch. Introduce the immutable snapshot and route the existing labels through it; any new label/copy returns to mockup/spec agreement.
- [ ] Run full test/check and integrationTest (connection state changed); commit `fix(ui): describe the established publish connection`.

### Task 8: Preserve effective subscription state on unsubscribe failure

**Files:** SubscriptionManager/State/Strip; `T/mqtt/SubscriptionManagerTest.kt`, `T/ui/subscriptions/SubscriptionStripUiTest.kt`, fake connection/broker test helpers. Requires gate D if representation changes.

**Interfaces:** Unsubscribe returns a typed result and is not swallowed. An effective filter with a failed removal remains matchable by `matchesActive(topic)` until it is actually removed/disconnected. Operation results apply only to the captured connection and current edit intent.

- [ ] Agree gate D presentation and edit ordering; update mockup/spec before code if new visuals/copy are needed.
- [ ] Extend the fake broker to return UnsubscribeOutcome.Refused and throw while connected. Test remove refusal preserves the old effective row and reason; edit refusal preserves old filter and never subscribes replacement. Positive remove succeeds; successful unsubscribe followed by failed subscribe shows the new failure.
- [ ] Test delayed UNSUBACK after disconnect/profile switch and remove/re-add of the same filter: old replies cannot remove or corrupt a current row. Assert continued matching for a refused but still-effective subscription.
- [ ] Run focused subscription tests; observe the hidden-refusal failures. Implement explicit result handling and effective-state presentation.
- [ ] Run full test/check and integrationTest; commit `fix(mqtt): report unsubscribe failures without hiding filters`.

### Task 9: Apply changed saved defaults at explicit reconnect

**Files:** create `K/ui/ProfileSessionController.kt`, `T/ui/ProfileSessionControllerTest.kt`; modify App and existing subscription/profile tests. Depends on Task 8 state semantics.

**Interfaces:** A small UI-independent ProfileSessionController tracks saved subscription defaults by profile id and whether they changed while connected. Its explicit-connect preparation loads pending saved defaults before connecting. Unchanged defaults preserve session-only strip edits; automatic recovery resends the current list. Profile switch resets the pending state for the selected profile.

- [ ] Test old/# connected → save new/# → explicit disconnect/connect same id: new/# is applied before subscribe. Test save while disconnected, multiple saves, save failure, switching profiles and restarting from the saved document.
- [ ] Test strip-only edits followed by explicit reconnect and automatic broker recovery: preserve current desired subscriptions when saved defaults did not change. No persistence of strip edits is introduced.
- [ ] Run focused controller/subscription tests and observe baseline ignoring changed defaults. Extract only the decision logic needed to make App's save/connect paths use one contract; avoid a general app-state rewrite.
- [ ] Run full test/check and integrationTest; commit `fix(profiles): apply edited subscriptions on reconnect`.

### Task 10: Reject oversized editor updates without corrupting text

**Files:** PublisherController/PublishPane, corresponding tests; mockup/spec/master. Requires gate C.

**Interfaces:** Enforce encoded UTF-8 bytes before accepting a Text draft edit, independent of any BasicTextField guard. Rejected updates preserve the previous draft/revision; UI exposes the approved field message. Copying an incoming large payload continues to produce Original, not editable Text.

- [ ] Agree gate C rejection policy/copy and update mockup/spec before code.
- [ ] Add exact-boundary ASCII cases (1,000,000 and 1,000,001 bytes), multibyte/supplementary characters, replacing a selection with oversized paste, deletion after rejection and controller calls that bypass the UI. Assert no partial/truncated text and previous revision preserved.
- [ ] Add headless editor feedback and read-only incoming 25 MB cases. Run focused controller/PublishPane tests and observe oversized text accepted on baseline.
- [ ] Implement bounded UTF-8 counting and rejection before assigning editor/draft state; keep zero-byte payload semantics. Do not allocate a full encoded copy merely to reject a large paste.
- [ ] Run full test/check; commit `fix(publisher): enforce the UTF-8 edit limit`.

### Task 11: Preserve source edits during Arch packaging

**Files:** `package-arch.sh`; create `T/packaging/PackageArchScriptTest.kt`. Independent; may move earlier.

**Interfaces:** Packaging may rewrite only its own generated pkgver change, restoring the pre-run value rather than HEAD. Preserve unrelated/pre-existing edits, exit code and existing committed-HEAD packaging behavior. Refuse concurrent invocations or conflicting external pkgver changes instead of overwriting them.

- [ ] Create disposable Git fixture plus fake makepkg. Test success, failure and handled interruption with dirty pkgdesc and dirty pkgver; assert exact user content survives. Test unrelated edits made during packaging survive, generated pkgver is restored, and a concurrent packaging attempt is rejected safely. Tests use POSIX shell and skip only on Windows, where Arch packaging is unsupported.
- [ ] Run `./gradlew test --tests '*PackageArchScriptTest*'`; observe current checkout-from-HEAD data loss.
- [ ] Replace whole-file git checkout with narrow restoration of the script-generated pkgver edit, save the original value, preserve other changes, and protect the temporary rewrite with a lock. On a conflicting pkgver edit, leave it intact and report cleanup needed. Use no real makepkg/install in tests.
- [ ] Run focused/full test/check and `sh -n package-arch.sh`; commit `fix(build): preserve local edits during Arch packaging`.

### Task 12: Whole-remediation review and release gates

**Files:** append `docs/evidence/review-remediation.md`, existing memory/release evidence; update master backlog/status and platform checklist only for checks actually completed.

**Interfaces:** Evidence names the exact version/commit, toolchain, machine, scenarios, configured budgets, outcomes and remaining user decisions. No unmeasured memory/performance claims.

- [ ] Independently review the combined changes against all nine findings and Review Focus cases. Add or fix a missing regression before declaring its finding resolved; do not promote the two unconfirmed race candidates from the old review into speculative fixes.
- [ ] Run `./gradlew check` and `./gradlew integrationTest` on the integrated tree; count XML tests/failures/errors/skips separately. Recheck the original PFX failure in the full suite and alone. Rerun timing-sensitive UiBridge failure before classifying it. Preserve all failure output.
- [ ] Run `loadBurst -PappDir`, normal/soak, cardinality, adversarial properties/depth and nested-JSON/cancellation probes with isolated config/state. Record RSS, plateau, ingress loss, structural/retained bytes and interaction limits. Keep fixtures distinct from O1's unconfirmed production distribution. Never run a known destructive unbounded input under the normal user's app.
- [ ] Produce Windows handoff commands for check/integration, packaged burst, soak and 150%/200% GUI checks. User validates file dialogs, PFX prompt, clipboard, publishing, restart and large viewer/copy. Do not mark Linux headless results as Windows acceptance.
- [ ] Reconcile O1/O2/O3, D14, manual checks and stale Windows backlog notes with actual evidence. Record unresolved user decisions; no signing/icon/publication work is silently added.
- [ ] Run required pre-commit check, commit append-only evidence as `docs: record review remediation gates`, and present resolved findings, measured limits and remaining release blockers. No push/merge without user instruction.

## Completion criteria

All nine findings have passing regressions and reviewed fixes; PFX cause is resolved or explicitly remains a release blocker; full unit/UI/static/integration checks pass without unexplained failures. Approved capacity policies are documented and measured. Manual/Windows checks and existing user-owned decisions remain visibly open until actually completed. Passing code checks alone never marks the release ready.

## Planning validation and handoff

This plan is a draft, not execution authorization. Builder review found no important missing question beyond the named gates A–D. File paths and links are checked against the reviewed baseline. For execution, recommend native implementation with one independent whole-branch review because the accounting tasks share interfaces; subagent-driven task/review execution is also available if the user prefers it. No implementation starts until design/policy review and execution choice.
