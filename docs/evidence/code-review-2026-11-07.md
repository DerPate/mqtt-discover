# MQTT Discover code review — 2026-11-07

Reviewed clean `main` at `0fb12917fd946c3db2c4ed9e9d96d5afa6264f74`. Read-only review of the current implementation, relevant tests, specification, master decision log, build/packaging and release evidence. No source changes, commits, pushes or GUI automation.

Assessment: serious defects remain. Address the four P1 findings before treating this build as release-ready. Existing passing tests do not cover these triggers.

## Findings

1. **P1 — JSON recognition allocates unrestricted formatted output.** `src/main/kotlin/app/mqttdiscover/publisher/DraftFactory.kt:39` and `publisher/DraftValidator.kt:131` call `JsonStreamFormatter.format` with `Int.MAX_VALUE` and cancellation disabled to decide whether input is JSON. `PublisherController.copyFrom` is called synchronously from `ui/App.kt:128`, so copying an incoming message blocks the UI. A bounded probe against freshly compiled current classes transformed valid 41,997-byte JSON (999 array levels, 20,000 zero values) into 42,017,998 output bytes in 748 ms. Larger inputs still below the 1,000,000-byte edit limit can expand toward gigabytes. Use parser-only recognition/validation with cancellation, and move copy parsing off the UI thread.

2. **P1 — MQTT 5 properties evade ingress and retained-state byte budgets.** `runtime/IngressQueue.kt:113` estimates only payload, topic and a fixed 128 bytes. `mqtt/PropertyMapping.kt:20` copies Correlation Data and User Properties; `runtime/HistoryStore.kt:31` and `runtime/TopicIndex.kt:48` account only for the main payload. Properties survive payload rejection/eviction. A current-class probe with empty payload plus 65,535 bytes each of Correlation Data and User Property text reported only 130 queue bytes despite at least 131,070 metadata bytes. Repeated 64 KiB properties can retain gigabytes across the default 100,000 history records while the payload ledger reports zero. Account and bound metadata in both ingress and retained state.

3. **P1 — Deep legal topics cause quadratic structural allocation.** `runtime/TopicIndex.kt:106` creates a node for every level, storing the entire accumulated path at line 112; only exact topics count toward the topology limit. A legal topic consisting of 4,095 slashes creates 4,096 nodes and 8,386,560 retained path characters while counting as one exact topic. At the legal 65,535-byte topic length, the path strings alone total 2,147,450,880 ASCII characters, exceeding the shipped 2 GiB heap once array/string/node/map overhead is included. One empty-payload message can exhaust memory. Bound structural allocation and avoid retaining every full prefix. The maximum-size destructive case was calculated from the verified allocation pattern, not executed.

4. **P1 — Structural ancestors bypass topology and payload admission limits.** `runtime/TopicIndex.kt:30` rejects new exact topics at capacity only if no structural node exists. `wouldTrack` at line 71 instead checks whether the node is already exact. `runtime/StateOwner.kt:128` therefore skips the memory governor for a structural ancestor that `apply` still accepts. Current-class probe with topology limit 1 and payload budget 10 bytes: `a/b` gives exact=1/ledger=10; then `a` gives exact=2/ledger=20, with zero untracked deliveries. Make the admission predicate and application use the same exact-topic criterion. This is a defect under the current provisional policy, independent of whether the user later approves pruning.

5. **P2 — Connected profile edits mislabel the publish destination.** `ui/App.kt:167` builds `PublishTarget` from the edited profile host but considers it connected by profile ID alone. Connect to A; edit that profile host to B; save without reconnecting. The banner says B and Connected while `PublishService` still uses the live connection to A. The connection bar likewise reads edited address/security at `ui/connection/ConnectionBar.kt:66`. Display the endpoint/security snapshot associated with the live connection until reconnect applies the edit.

6. **P2 — Negative unsubscribe results disappear.** `mqtt/SubscriptionManager.kt:158` discards `UnsubscribeOutcome.Refused` and logs success; removal deletes the row at line 85, and edit proceeds with the replacement at lines 68–69. The MQTT 5 adapter returns refusal for a negative UNSUBACK. If the broker denies unsubscribe, the original subscription can remain effective while disappearing from the editor. Exceptions are swallowed too. Keep effective state visible and report partial failure. Existing tests cover subscription refusal, not unsubscribe refusal.

7. **P2 — Saved active-profile subscription edits do not apply on reconnect.** `ui/App.kt:212` loads edited defaults only when saving while already disconnected; the other load effect at line 163 depends only on profile ID. Connect with `old/#`, edit saved defaults to `new/#`, save, disconnect and reconnect the same profile: the manager resends its old session list, contradicting the reconnect notice at line 208. Reload changed saved defaults at the appropriate explicit reconnect boundary while preserving intentionally session-only strip edits.

8. **P2 — Pasting bypasses the payload editor limit.** `ui/publish/PublishPane.kt:210` forwards arbitrary text changes and `ui/publish/PublisherController.kt:150` accepts them without an encoded-byte bound. Paste more than 1 MB into a text draft: it remains fully editable. Incoming-copy handling alone checks the edit limit. This violates D4/spec sections 5–6 and allows large Compose editor/undo buffers. Enforce the configured byte limit at the editor update boundary. No memory peak is claimed for this path.

9. **P2 — Arch packaging deletes uncommitted PKGBUILD edits.** `package-arch.sh:17` installs an EXIT trap that checks out the entire file from HEAD, although its comment says only the generated `pkgver` line needs restoration. In a disposable Git fixture, a failing fake `makepkg` exited 1 and the script erased an unrelated uncommitted `pkgdesc` edit. Preserve/restore the original file or restrict restoration to the generated change. The real checkout was not modified by this reproduction.

Abbreviated Kotlin paths above are relative to `/mnt/c/Users/domin/git/mqtt-discover/src/main/kotlin/app/mqttdiscover`; `package-arch.sh` is at repository root.

## Outstanding release work

The master plan and `docs/evidence/release-gates.md` still leave O1 (representative payload/burst distribution), O2 (benchmark hardware/supported OS versions), O3 (topology policy wording/confirmation), and D14 (PUBREC-level QoS 2 outcome confirmation) open. Manual checks remain for file dialogs/certificate paths, PFX password flow, clipboard/publishing, restart behavior, 25 MB inspect/copy/republish, interaction latency under load, Windows soak and HiDPI at 150%/200%. See `docs/release/platform-smoke.md` for the actual per-platform status. Windows build, MSI installation/upgrade/uninstall and some load evidence were already recorded on 2026-11-07; older backlog statements that all Windows work is open are stale. Optional diff/export (slice 5) is explicitly outside the first release. Signing, publication/tag decisions and final icon remain open.

## Review limits and declined candidates

- Same-profile reconnect retaining the workspace/generation is explicitly tested and was treated as intended behavior.
- No concrete hostname-verification or TLS-mode fallback bypass was found in the reviewed code; this is not an exhaustive security audit.
- Potential adapter CONNACK/disconnect ordering and publisher pre-dispatch connection-capture races were not deterministically reproduced and are excluded from findings. A socket probe was blocked by sandbox permissions. Existing isolation tests cover several switch cases, not every ordering.
- Empty Content Type/Correlation Data presence preservation was considered but not promoted without completing end-to-end verification.
- Search request tokens and selection revisions guard stale results. Active-profile deletion is blocked. Subscription-strip edits are intentionally session-only.
- No fresh load, memory plateau, native platform or GUI acceptance run was performed. Bounded probes establish the specific behavior above; previous evidence remains historical.

## Verification

Initial `./gradlew --no-daemon check` failed at detekt with `java.io.IOException: Input/output error`; its complete output is `/tmp/mqtt-discover-review-check.log`. The subsequent `test spotlessCheck detekt --continue --stacktrace` completed successfully (exit 0): **347 tests, 0 failures, 0 errors, 0 skipped**, counted from 57 XML reports; formatting and detekt passed. Log: `/tmp/mqtt-discover-review-verification.log`. The transient detekt error did not reproduce; its cause was not established and no source fix was made.

The full broker suite completed with **32 tests: 31 passed, 1 failed, 0 errors, 0 skipped** (exit 1, 7m17s). `AppGraphIT` timed out waiting 15 seconds for Connected after the correct PFX password at line 60. The focused rerun (`integrationTest --tests '*AppGraphIT*'`) also failed at the same step (1 test, 1 failure, exit 1, 1m55s). This is a repeatable verification failure in this Linux/WSL environment, not an established application root cause. The test waits at `src/test/kotlin/app/mqttdiscover/AppGraphIT.kt:60`. Focused log: `/tmp/mqtt-discover-review-pfx-rerun.log`. Investigate before declaring the release gates passed; no speculative source fix was made. Original XML results are preserved at `/tmp/mqtt-discover-review-integration-results`; log: `/tmp/mqtt-discover-review-integration.log`.

Complete failure output:

```text
build/test-results/integrationTest/TEST-app.mqttdiscover.AppGraphIT.xml
walk-through over mTLS with a PFX bundle()
kotlinx.coroutines.TimeoutCancellationException: kotlinx.coroutines.TimeoutCancellationException: Timed out waiting for 15000 ms
kotlinx.coroutines.TimeoutCancellationException: Timed out waiting for 15000 ms
	at _COROUTINE._BOUNDARY._(CoroutineDebugging.kt:42)
	at kotlinx.coroutines.flow.StateFlowImpl.collect(StateFlow.kt:406)
	at kotlinx.coroutines.flow.FlowKt__ReduceKt.first(Reduce.kt:179)
	at app.mqttdiscover.AppGraphIT$walk-through over mTLS with a PFX bundle$1$1$awaitState$2.invokeSuspend(AppGraphIT.kt:47)
	at app.mqttdiscover.AppGraphIT$walk-through over mTLS with a PFX bundle$1.invokeSuspend(AppGraphIT.kt:60)
Caused by: kotlinx.coroutines.TimeoutCancellationException: Timed out waiting for 15000 ms
	at kotlinx.coroutines.TimeoutKt.TimeoutCancellationException(Timeout.kt:281)
	at kotlinx.coroutines.TimeoutCoroutine.run(Timeout.kt:243)
	at kotlinx.coroutines.EventLoopImplBase$DelayedRunnableTask.run(EventLoop.common.kt:498)
	at kotlinx.coroutines.EventLoopImplBase.processNextEvent(EventLoop.common.kt:256)
	at kotlinx.coroutines.DefaultExecutor.run(DefaultExecutor.kt:105)
	at java.base/java.lang.Thread.run(Thread.java:1474)
```

Standalone current-source probes: `/tmp/RuntimeReviewProbe.java` and `/tmp/MqttReviewJsonProbe.java`. Root recompiled them against fresh `build/classes/kotlin/main` before rerunning. The packaging reproduction used `/tmp/mqtt-review-package-islbcqyu`.

Final checkout verification: the checkout was clean at review start and during verification, but a concurrent edit to `build.gradle.kts` appeared at the end (mksquashfs now receives `-mem 256M`). I did not make or overwrite it. That packaging change was not exercised by this review; the findings target HEAD `0fb1291`. No application source was changed by the reviewer.

This review is preserved with the remediation design and plan. References to `/tmp` identify the original session artifacts; the findings and complete failure text are copied here so the plan does not depend on those temporary files.
