# Review remediation evidence (2026-11-08)

Branch `fix/review-remediation`, cut from `main` at `ea05224`. Findings: [code review 2026-11-07](code-review-2026-11-07.md). Design: [remediation design](../superpowers/specs/2026-11-07-review-remediation-design.md) (gates A–D approved, D24–D27). Plan: [remediation plan](../superpowers/plans/2026-11-07-review-remediation.md).

## Environment

| | |
| --- | --- |
| Machine | WSL2 on the user's Windows machine, kernel 6.18.33.2-microsoft-standard-WSL2, 24 logical CPUs, 15 GB RAM visible to WSL (not a confirmed benchmark machine — O2) |
| JDK | OpenJDK 25.0.4 (Debian build) |
| Broker | `hivemq/hivemq-ce:2026.5` in Docker (Testcontainers) |
| Checkouts | Linux filesystem worktrees under `/home` (ext4); the user's checkout is on `/mnt/c` (Windows filesystem via 9p) |

## Findings and regressions

| Finding | Fix commit (subject) | Regression tests (failed on the old code first) |
| --- | --- | --- |
| R1 JSON recognition formatted unbounded output | `fix(publisher): validate JSON without formatting output` | `JsonValidationTest`; `DraftFactoryTest` "amplifying JSON just below the edit limit…" — 999,999-byte nested JSON **crashed the test JVM with `Java heap space`** on the old code, 0.05 s on the new; `PublisherControllerTest` copy runs off the UI thread and is superseded by later copy/edit/reset/switch |
| R2 MQTT 5 properties outside every budget | `fix(runtime): account for MQTT property storage`, `fix(runtime): bound retained metadata under pressure` | `RecordFootprintTest`, `PayloadLedgerTest`, `IngressQueueTest`, `MetadataRetentionTest`, `InspectPaneUiTest`, `DraftFactoryTest`; `PublishRoundTripIT` property-only broker traffic stays within a 200,000-byte budget |
| R3 deep topics allocate quadratically | `fix(runtime): bound structural topic allocations` | `TopologyCapacityTest` (4,095- and 65,534-slash topics rejected before any node exists, 0.01 s), `TreePaneUiTest` capacity marker |
| R4 structural ancestors bypass admission | `fix(runtime): enforce exact-topic admission for ancestors` | `TopicIndexTest`, `StateOwnerTest` (probe from the review: exact=2/ledger=20 → now 1 and ≤10) |
| R5 edited profile mislabels the live connection | `fix(ui): describe the established publish connection` | `LiveConnectionDisplayTest`, `ConnectionBarUiTest`, `ConnectionManagerTest` |
| R6 unsubscribe refusals hidden | `fix(mqtt): report unsubscribe failures without hiding filters` | `SubscriptionManagerTest` (refused/throwing remove and edit, delayed replies), `SubscriptionStripUiTest` |
| R7 saved defaults ignored on reconnect | `fix(profiles): apply edited subscriptions on reconnect` | `ProfileSessionControllerTest`, `SubscriptionManagerTest` end-to-end with the fake broker |
| R8 paste bypasses the edit limit | `fix(publisher): enforce the UTF-8 edit limit` | `PublisherControllerTest` (exact ASCII boundary, multibyte, supplementary, oversized paste), `PublishPaneUiTest` |
| R9 packaging deletes PKGBUILD edits | `fix(build): preserve local edits during Arch packaging` | `PackageArchScriptTest` (disposable repository, fake makepkg: success, failure, SIGTERM, concurrent edit, concurrent run) |

Beyond the review: records on an existing topic now reuse the node's path string, so 100,000 history records no longer each hold a private copy of a long topic (same class as R2/R3).

## Structural budget estimator (D25)

Temporary probe test (not committed), 100,000 topics each, heap after GC: cardinality fixture `load/card/g-N/t-N` measured 33,759,544 B against an estimate of 33,767,722 B; unique seven-level paths measured 257,130,904 B against 241,622,240 B. The per-node constant was raised from 200 to 240 bytes so both estimates sit above the measurement. Consequence: about 100,000 topics with unique seven-level paths exceed 64 MiB, and roughly a quarter of them would be tracked; the agreed fixtures fit.

## Verification runs

| Run | Result |
| --- | --- |
| `./gradlew check` after every task | Pass; final 433 unit/UI tests, 0 failures/errors/skips (baseline at `ea05224`: 350) |
| `./gradlew integrationTest` at `05d6a61` (Tasks 2–6) | 32 tests, 0 failures, 0 errors, 0 skipped (4,189 s, run alongside unit builds) |
| `./gradlew integrationTest` at the Task 9 commit | 32 / 0 / 0 / 0 (272 s) |
| `./gradlew integrationTest` at `13459dc` (with the new broker test) | 33 / 0 / 0 / 0 (266 s) |
| `loadCardinality`, run `cardinalityGrowth-20261108-104928` | 130,000 received/processed, ingress loss 0, 30,000 untracked (all at the exact-topic cap; the structural budget rejected none), peak 1,004 callbacks/s, frame p95 16 ms, peak RSS 832 MB (2026-11-04: 828 MB) — **Pass** |
| `loadBurst` (classpath JVM), run `retainedBurst-20261108-105208` | 20,001 received/processed, loss 0, peak 10,076 callbacks/s, display p95 35 ms, peak RSS 693 MB — **Pass** |

Not run in this session: `loadNormal`/`loadLarge` soak (30 min), `loadBurst -PappDir` (packaged app), `viewerProbe`, any Windows build or GUI check.

## PFX walkthrough (`AppGraphIT`, Task 1)

| Where | Code | Result | Test time |
| --- | --- | --- | --- |
| ext4 worktree | branch, in the three full suites above | Pass ×3 | — |
| ext4 worktree | branch `13459dc`, `--tests '*AppGraphIT*' --rerun-tasks` | Pass ×3 | 15–17 s per Gradle run |
| ext4 worktree | `main` `ea05224` | Pass | 6.5 s |
| `/mnt/c` checkout | `main` `ea05224`, `--rerun-tasks` | **Fail**: timeout waiting 15 s for Connected after the correct password (same as the review) | 158 s |
| `/mnt/c` checkout | `main` `ea05224`, `--no-daemon` | Pass | 45 s |

The same commit passes every time from the Linux filesystem and is intermittent from the `/mnt/c` checkout, where the whole test runs 7–25× slower. The failure comes from that environment, not from the app's PFX handling on Linux. The stage that exceeds 15 s was not measured (the test's `AppGraph` writes no log file, and reading the user's real log directory is off limits), so per the plan no timing change was made. **The gate stays open** until either the stage is measured from `/mnt/c` or integration tests are agreed to run from a Linux-filesystem checkout.

## Still open

O1, O2, O3 (topology wording; D25 adds the capacity marker without pruning), D14, all manual GUI checks (file dialogs, PFX prompt, clipboard, publish, restart, 25 MB inspect/copy, HiDPI) and every Windows check. Signing, icon and publication remain separate decisions.
