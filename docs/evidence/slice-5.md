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
- Load run started on Windows; results not recorded yet.

## Open

- `./gradlew loadBurst` comparison with `release-gates.md` (Changes view closed).
- OpenWiki update (local OpenWiki tools; needs a Claude Code restart to load the MCP server).
- Manual checks on Linux and Windows: step through a JSON topic's history in Changes, set a base, let it fall out of history, clear it; export a subtree in both modes and run `jq 'select(.kind == "message") | .topic'` on the file; cancel an export of a large subtree.
