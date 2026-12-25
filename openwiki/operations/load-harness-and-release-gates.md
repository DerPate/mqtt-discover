---
type: operations
title: Load harness and release gates
description: How the loadtest source set measures the spec §17 gates — scenario fixtures, the paced MQTT 5 load generator, the run lifecycle that starts the app as a child process (classpath JVM or packaged app directory) with isolated config and state, the off-screen viewer scroll probe, and which run.json and report.json fields answer each gate.
tags: [load-testing, release-gates, performance, memory, evidence]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-763f9bfa8ae576f897049e9b
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/LoadGenerator.kt
  - id: openwiki-source-c98438c96bb5e41ce98ee4a2
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/PackagedLauncher.kt
  - id: openwiki-source-681d94731f84b31331bd739d
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/RunRecord.kt
  - id: openwiki-source-e57d0266444aa9f2fde436cb
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/ScenarioRunner.kt
  - id: openwiki-source-f3bc6fd4d5d4c07ff9a3d6f4
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/Scenarios.kt
  - id: openwiki-source-a7e9448a67f1ef4898e152ca
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/ViewerScrollProbe.kt
  - id: openwiki-source-43eec17d41d9d9e06fbb506d
    resource: repo://src/loadtest/kotlin/app/mqttdiscover/load/WorkspaceProbe.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Load harness and release gates

The `loadtest` Gradle source set (`src/loadtest/kotlin/app/mqttdiscover/load`) compiles against the main and test outputs, so it can reuse `HiveMqTlsBroker` and `TestPki` from the tests. Six `JavaExec` tasks run `ScenarioRunnerKt` with a scenario name: `loadNormal`, `loadBurst`, `loadLarge`, `loadCardinality`, and for workspace tabs (D34) `loadWorkspaces` and `loadWorkspacesNormal`; they pass `-Pduration`, `-Pbroker`, `-Ptls` and the shared `appJvmArgs` through. Two in-process probes complete the set: `viewerProbe` (off-screen scroll, below) and `workspaceProbe` (four workspaces with 25 MB messages, or open/close cycles). How-to and options are in `docs/evidence/README.md`.

## Scenarios (`Scenarios`)

| Scenario | Fixture (spec §17) | Default duration |
| --- | --- | --- |
| `normal` | 250 exact topics, 500 msg/s, 1 KiB payloads | 30 min |
| `retainedBurst` | 20,000 retained topics preloaded, then the app subscribes; the broker delivers the burst, no client-side throttle | 2 min |
| `largeMessage` | normal traffic plus 25,000,000-byte text, pretty JSON and single-line minified JSON halfway through | 5 min |
| `cardinalityGrowth` | 1,000 new topics/s, past the 100,000-topic limit | 130 s |
| `workspacesMixed` | four workspace tabs, one receiving the 20,000-message retained burst, three the normal stream; tabs rotate every 10 s | 5 min |
| `workspacesNormal` | four workspace tabs, each receiving the full normal stream (2,000 deliveries/s in total) | 5 min |

`-Pduration=PT…` overrides the duration; `-Pbroker=host:port -Ptls=profiles.json` targets an external broker (last active profile, PEM key without password, no username); the runner then clears the retained probe and burst set it published, so the shared broker is left as it was found.

`-PappDir` makes the task depend on `createDistributable` and run the **packaged app directory** (bundled runtime, jlink module set) instead of the classpath JVM; this is how a missing JDK module would show up. These fixtures stand in for real traffic until open decision O1 provides a measured distribution.

## Load generator

`LoadGenerator` opens four async MQTT 5 clients. Topic index *i* always uses client *i* mod 4, so per-topic order holds. A semaphore bounds unacknowledged sends (2,000), and `paced` sends on a fixed schedule: a late tick catches up instead of skipping, so the target rate is kept on average. Sent and failed counts come from the publish futures.

## Run lifecycle (`ScenarioRunner`)

1. Create `build/loadtest/<scenario>-<timestamp>/`. Without `--broker`, start HiveMQ CE (`hivemq/hivemq-ce:2026.5`) with an mTLS listener for the app and a plain listener for the generator.
2. Write a profiles document into the run directory (subscription `load/#`, QoS 1). For a workspace scenario it writes one profile per tab (`load-0` … `load-3`, each with its own client ID, subscribed to the burst or the normal subtree plus the probe) and stores the four tabs in the document, so the app restores them on start.
3. Publish a retained probe on `load/probe`, plus the retained preload for the burst scenario, and wait for all acknowledgments.
4. Start the app as a **child process**, with `-Dmqttdiscover.report=<run>/report.json` and `-Dmqttdiscover.autoconnect=true` (which connects every restored tab), plus `-Dmqttdiscover.cycleTabs=10` for workspace scenarios so the selected tab changes during the run without input automation: either a JVM on the runner's classpath with the shared `appJvmArgs`, or (with `-PappDir`) the packaged launcher, which takes the two properties through `JAVA_TOOL_OPTIONS`. `XDG_CONFIG_HOME`/`APPDATA` point at `<run>/config` and `XDG_STATE_HOME`/`LOCALAPPDATA` at `<run>/state`, so the run never reads or writes the user's own profiles or logs; app output goes to `<run>/app.log`. (A child process instead of `./gradlew run` so that SIGTERM reaches the app and its shutdown hook writes the final report.)
5. Wait until the report shows the probe (and, for the burst, the whole retained set) as received: that means the app has subscribed. For workspace scenarios, every workspace in the report's `workspaces` list must have processed (or lost) its probe and, for the burst tab, the retained set.
6. Drive the scenario, wait for all acknowledgments, then wait until the report's received count covers everything sent and processing has caught up — per workspace for workspace scenarios.
7. Stop the app (SIGTERM; forced after 30 s), read the final `report.json`, and write `run.json` (`RunRecord`): fixture, broker, client version, subscription, JVM args (for a packaged run, read from the launcher's `java-options=` lines by `readPackagedJvmArgs`: `lib/app/mqtt-discover.cfg` on Linux, `app/mqtt-discover.cfg` on Windows, so the evidence never records guessed arguments; `PackagedLauncherTest`), the app directory, exit code, generator counts and achieved send rate, the per-workspace counters of a workspace run, and a summary.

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

Exit code 143 in `run.json` is the expected SIGTERM on Linux. On Windows `Process.destroy()` terminates the app without its shutdown hook, so the last periodic report write is the final one.

## Viewer scroll probe

`./gradlew viewerProbe [-Pvariant=styled|plain|hex|base64|formatted|folding] [-Pframes=6000]` renders the real `PayloadRows` (or, for `hex` and `base64`, the `EncodedPayloadViewer` over `EncodedPayloadRows`) off-screen (`ImageComposeScene`, Skia raster, 1200×900 at density 1.5) over a 25,000,000-byte single-line minified JSON and scrolls it with in-scene wheel events, one per frame, with the shipped JVM settings. It samples resident memory (OSHI) and used heap every 250 frames and prints the peak. It uses no OS input injection, so it is safe on Wayland; it scrolls much faster than a hand and is a harsher stand-in for the manual large-payload scroll. Two variants were added with the JSON viewer features: `formatted` scrolls a formatted copy just below the 16 MB formatting budget through `PayloadViewer`, and `folding` does the same with the fold column and folds or opens every block every 100 frames (D49). The `styled` and `plain` variants also time ten rebuilds of the row index at different wrap widths (`rewrapMs first=… median=…`, D50) before scrolling. Its numbers before and after `PaintedRowText`, and the folding and rewrap measurements, are in `docs/evidence/memory.md` (see [JSON folding and wrap to width](../payload/json-folding-and-wrap.md)).

## Workspace probe

`./gradlew workspaceProbe -Pmode=large|cycles [-Pcycles=N] [-Pnmt]` runs an `AppGraph` in process against a HiveMQ CE container, with temporary configuration:

- `large`: four workspaces on their own topic subtrees, each receiving small JSON traffic and one 25,000,000-byte message; in each one a message is pinned, the 25 MB message is copied into the draft, the subtree is exported and two messages are compared; then the visible workspace's 25 MB payload is scrolled as Hex and Base64 through the real viewer. It reports export lines, comparisons, pins, payload storage in use and peak RSS.
- `cycles`: N (default 100) cycles of open, connect, receive 50 messages, close; it checks that no tab, client-ID lease or shared reservation is left and records threads and RSS per cycle. `-Pnmt` adds Native Memory Tracking to separate heap growth from native growth.

## Evidence

Per-slice evidence lives in `docs/evidence/slice-N.md` (slice 5's open item is a `loadBurst` comparison with the Changes view closed); slice 4 adds `docs/evidence/memory.md` (memory envelope runs) and `docs/evidence/release-gates.md` (the §17 table and the §9 acceptance list). Slice 6 (everyday tools and workspace tabs) has `docs/evidence/2026-12-05-binary-views/`, `2026-12-05-topic-search/` and `2026-12-05-workspaces/` (four-workspace runs, the 25 MB probe, 300 close/reopen cycles with NMT showing no native growth, and single-workspace reruns). `2026-12-06-memory-sampling/` records why the resident-memory read moved off the state-owner thread (a 13–50 ms OSHI read on Windows stretched revision gaps past 300 ms in `TreeIT`). `release-gates.md` has one section per release (0.2.1 through 0.4.0 so far) with the `check`, `integrationTest` and site results on the release commit and what was not run; the 0.4.0 section also records the tour UI test hang on the CI agent and its fix. `mutation-testing-spike-2026-12-25.md` holds the PIT spike (see [Mutation testing](../testing/mutation-testing.md)). Platform checks are in `docs/release/platform-smoke.md` (see [Packaging](packaging.md)). Evidence files are history: new runs get new sections, old numbers and the former `mqtt-explorer` names stay as recorded.

## Related pages

- [Diagnostics and logging](diagnostics-and-logging.md)
- [Packaging](packaging.md)
- [Testing and code quality](../testing/test-strategy.md)
- [Mutation testing](../testing/mutation-testing.md)
