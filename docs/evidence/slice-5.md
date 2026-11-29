# Slice 5 — Message diff and JSON Lines export: evidence

Branch `feat/slice-5-diff-export`, Windows 11 Pro, JDK 25 toolchain, Docker 29.9.3. Recorded 2026-11-28.

## Automated

| Run | Result |
| --- | --- |
| `./gradlew check` (spotless, detekt, unit and Compose UI tests) | 565 tests, 0 failed, 12 skipped |
| `./gradlew integrationTest` (HiveMQ CE through Testcontainers), run alone | 34 tests, 0 failed |

A first `integrationTest` run in parallel with unit-test runs failed 3 of 10 executed tests (HiveMQ container startup failed for `HiveMqConnectionIT` and `PublishRoundTripIT`, `TreeIT` lost its broker connection); the rerun on its own passed. Slice 5 does not change broker or connection code.

The read-only-directory export test is skipped on Windows and has to run on Linux.

## Review

One whole-branch review: 0 critical, 3 important findings fixed with regression tests in `5cfca10` (compare holds after a request cancelled before dispatch, Changes view mode after leaving Inspect, export stuck in "Exporting…"); 6 minor findings deferred.

## Manual, Windows (user, 2026-11-28)

- Exported a whole subtree with about 20,000 messages: completed without problems.
- Cancel of a running export not tried by hand: the 20,000-message export finished too fast to cancel. The user will check it on a longer production export. Cancellation is covered by `JsonLinesExporterTest` (`cancel leaves no file and releases the records`, `cancel before the export starts ends as cancelled`).
- Load run below.

## Retained burst, Windows (user, 2026-11-28)

`./gradlew loadBurst` on the branch, run `build/loadtest/retainedBurst-20261128-175134` (Changes view and export not used during the run).

| Metric | This run | Windows 2026-11-07 (release-gates.md) |
| --- | --- | --- |
| Received / processed | 20,001 / 20,001 | 20,001 |
| Ingress loss, payloads rejected, history evicted | 0, 0, 0 | loss 0 |
| Peak callbacks/s | 11,950 (mean active 6,667) | 9,326 |
| Callback → processed p95 / max | 6 ms / 44.7 ms | — |
| Handoff → display p95 / max | 59 ms / 239.9 ms | — |
| Frame p95, frames over 250 ms | 18 ms, 2 | — |
| Peak RSS | 1,482,620,928 B (1.48 GB) | 1.09 GB |

The burst gate holds (≥ 2,000 deliveries/s at the callback, zero ingress loss). Peak RSS is 0.39 GB higher than the 2026-11-07 Windows run. That run was on an older `main`, so this comparison does not attribute the difference to slice 5; a `loadBurst` on current `main` on the same machine would. Accepted by the user 2026-11-28 without that baseline: 1.48 GB stays well under the 4 GB ceiling. `residentSlopeBytesPerMinuteLast10Min` (333 MB/min) comes from a 2-minute burst and is not a soak measurement.

## OpenWiki (2026-11-28)

Updated with the local OpenWiki tools: a slice 5 update (`aadd6ce`), then a full update of every page after the rename and the slices since (`877373c`).

## Open

- Manual checks on Linux and Windows: step through a JSON topic's history in Changes, set a base, let it fall out of history, clear it; export a subtree in both modes and run `jq 'select(.kind == "message") | .topic'` on the file; cancel an export of a large subtree.
