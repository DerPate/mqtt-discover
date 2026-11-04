---
type: workflow
title: Load harness and release gates
description: The loadtest source set that reproduces the spec §17 runs — scenarios, the paced load generator, the scenario runner that starts the app as a child JVM with autoconnect and a diagnostics report — and how to read run.json and report.json against the release gates.
tags: [load-test, performance, release, evidence, hivemq]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-69252f681252382df5611fa5
    resource: repo://src/loadtest/kotlin/app/mqttexplorer/load/LoadGenerator.kt
  - id: openwiki-source-2ec4c449429310605361475d
    resource: repo://src/loadtest/kotlin/app/mqttexplorer/load/RunRecord.kt
  - id: openwiki-source-2471ce7d4b1b02ea1b29ba45
    resource: repo://src/loadtest/kotlin/app/mqttexplorer/load/ScenarioRunner.kt
  - id: openwiki-source-c3d86d21e2c8de5af3384155
    resource: repo://src/loadtest/kotlin/app/mqttexplorer/load/Scenarios.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Load harness and release gates

The `loadtest` Gradle source set (`src/loadtest/kotlin/app/mqttexplorer/load`) compiles against the main and test outputs, so it can reuse `HiveMqTlsBroker` and `TestPki` from the tests. Four `JavaExec` tasks run `ScenarioRunnerKt` with a scenario name: `loadNormal`, `loadBurst`, `loadLarge`, `loadCardinality`. How-to and options are in `docs/evidence/README.md`.

## Scenarios (`Scenarios`)

| Scenario | Fixture (spec §17) | Default duration |
| --- | --- | --- |
| `normal` | 250 exact topics, 500 msg/s, 1 KiB payloads | 30 min |
| `retainedBurst` | 20,000 retained topics preloaded, then the app subscribes; the broker delivers the burst, no client-side throttle | 2 min |
| `largeMessage` | normal traffic plus 25,000,000-byte text, pretty JSON and single-line minified JSON halfway through | 5 min |
| `cardinalityGrowth` | 1,000 new topics/s, past the 100,000-topic limit | 130 s |

`-Pduration=PT…` overrides the duration; `-Pbroker=host:port -Ptls=profiles.json` targets an external broker (last active profile, PEM key without password, no username). These fixtures stand in for real traffic until open decision O1 provides a measured distribution.

## Load generator

`LoadGenerator` opens four async MQTT 5 clients. Topic index *i* always uses client *i* mod 4, so per-topic order holds. A semaphore bounds unacknowledged sends (2,000), and `paced` sends on a fixed schedule: a late tick catches up instead of skipping, so the target rate is kept on average. Sent and failed counts come from the publish futures.

## Run lifecycle (`ScenarioRunner`)

1. Create `build/loadtest/<scenario>-<timestamp>/`. Without `--broker`, start HiveMQ CE (`hivemq/hivemq-ce:2026.5`) with an mTLS listener for the app and a plain listener for the generator.
2. Write a profiles document into the run directory (subscription `load/#`, QoS 1).
3. Publish a retained probe on `load/probe`, plus the retained preload for the burst scenario, and wait for all acknowledgments.
4. Start the app as a **child JVM** on the runner's classpath, with the shared `appJvmArgs`, `-Dmqttexplorer.report=<run>/report.json` and `-Dmqttexplorer.autoconnect`, and with `XDG_CONFIG_HOME`/`APPDATA` pointing at the run directory. (A child JVM instead of `./gradlew run` so that SIGTERM reaches the app and its shutdown hook writes the final report.)
5. Wait until the report shows the probe (and, for the burst, the whole retained set) as received: that means the app has subscribed.
6. Drive the scenario, wait for all acknowledgments, then wait until the report's received count covers everything sent and processing has caught up.
7. Stop the app (SIGTERM; forced after 30 s), read the final `report.json`, and write `run.json` (`RunRecord`): fixture, broker, client version, subscription, JVM args, exit code, generator counts and achieved send rate, and a summary.

The app window opens during a run; interaction checks in the release gates are done by hand in that window.

## Reading the gates

`RunRecord.summarize` extracts what the gates need from the report:

| Gate (spec §17) | Where to look |
| --- | --- |
| Zero ingress drops | `summary.ingressLoss` = 0 |
| Burst ≥ 2,000 callback deliveries/s | `report.json` `callbackRate.perSecond` during the burst; `summary.peakCallbackPerSecond` |
| Display staleness ≤ 1 s | the three `latency` stages (p95); `PROCESSED_TO_HANDOFF` is bounded by the 250 ms flush |
| Memory ≤ 4,000,000,000 bytes, plateau | `summary.peakResidentBytes`; `summary.residentSlopeBytesPerMinuteLast10Min` (least squares over the last 10 minutes of samples) |
| Interaction p95 < 100 ms, no stall > 250 ms | `summary.frameP95Ms`, `summary.framesOver250Ms` |
| Cardinality safeguard | `summary.untrackedDeliveries` > 0 with no crash and flat memory |

Exit code 143 in `run.json` is the expected SIGTERM.

## Evidence

Per-slice evidence lives in `docs/evidence/slice-N.md`; slice 4 adds `docs/evidence/memory.md` (memory envelope runs) and `docs/evidence/release-gates.md` (the §17 table and the §9 acceptance list). Platform checks are in `docs/release/platform-smoke.md` (see [Packaging](packaging.md)).

## Related pages

- [Diagnostics and logging](diagnostics-and-logging.md)
- [Packaging](packaging.md)
- [Testing](../testing/test-strategy.md)
