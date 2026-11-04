# Load scenarios

The `loadtest` source set holds a load generator and a scenario runner for the spec §17 runs. Each run starts the app as a separate JVM with `-Dmqttexplorer.report` and `-Dmqttexplorer.autoconnect`, drives traffic, stops the app, and writes a run directory:

```
build/loadtest/<scenario>-<yyyyMMdd-HHmmss>/
  run.json      # RunRecord: fixture, broker, client version, generator counts, summary (received, loss, callback rate, latency, frames, memory)
  report.json   # the app's DiagnosticsReport: environment, latency per stage, frame stats, callback rate per second, counters, memory samples
  app.log       # the app's console output
  config/       # the profiles document the app used (no secrets)
  state/        # the app's mqtt-explorer.log for this run
```

The app window opens during a run. Leave it alone unless the scenario asks you to interact with it (release gates, §17 interaction checks).

## Scenarios

| Task | Scenario | Fixture (spec §17) | Default duration |
| --- | --- | --- | --- |
| `loadNormal` | normal | 250 exact topics, 500 msg/s, 1 KiB UTF-8 payloads, QoS 0 | 30 min |
| `loadBurst` | retainedBurst | 20,000 exact retained topics preloaded (QoS 1), then the app subscribes `load/#` (QoS 1); no client-side throttle | 2 min |
| `loadLarge` | largeMessage | normal traffic, plus 25,000,000-byte text, pretty JSON and single-line minified JSON halfway through | 5 min |
| `loadCardinality` | cardinalityGrowth | 1,000 new topics/s until past the topology limit (100,000) | 130 s |

Options (Gradle properties):

- `-Pduration=PT2M`: override the duration (ISO-8601).
- `-PappDir`: build the app directory (`createDistributable`) and start the app through its launcher and bundled runtime instead of the runner's classpath JVM; `run.json` then records the `.cfg` JVM options and `appImage`.
- `-Pbroker=host:port -Ptls=/path/to/profiles.json`: use an external broker. The runner takes the last active profile from that document; its identity must be a PEM key without a password and no username. Without these options the runner starts `hivemq/hivemq-ce` with mTLS through Testcontainers (Docker required) and the generator publishes on the plain listener.

The runner waits for a retained probe on `load/probe` to know the app has subscribed, so the first callback delivery is the probe. At the end of every run, failed ones included, it clears the probe and the `loadBurst` retained set (empty retained publishes), so a shared broker is left as it was. The app's config and log directories (`XDG_CONFIG_HOME`/`APPDATA`, `XDG_STATE_HOME`/`LOCALAPPDATA`) point into the run directory (`config/`, `state/`), so a run never touches your own profiles or log.

## Linux

```
./gradlew loadNormal -Pduration=PT2M     # smoke
./gradlew loadNormal                     # full 30 min soak
./gradlew loadBurst
./gradlew loadLarge
./gradlew loadCardinality
```

## Windows

Same tasks through `gradlew.bat` in a Developer PowerShell, with Docker Desktop running (or `-Pbroker`/`-Ptls` for an external broker):

```
.\gradlew.bat loadNormal -Pduration=PT2M
.\gradlew.bat loadBurst
```

The runner sets `APPDATA` for the app process, so the run's profiles document is used instead of your own. Resident memory comes from OSHI (working set on Windows); cross-check it once with Task Manager or `Get-Process -Name java | Select WorkingSet64`.

## Reading the gates

- **Burst gate:** `report.json` → `callbackRate.perSecond` must reach ≥ 2,000 deliveries/s during the burst, and `counters.ingressLoss` must be 0.
- **Staleness:** the three `latency` stages together stay below 1 s at p95 (`PROCESSED_TO_HANDOFF` is bounded by the 250 ms flush interval).
- **Memory:** `memory.peakResidentBytes` ≤ 4,000,000,000; `summary.residentSlopeBytesPerMinuteLast10Min` < 1,048,576 after warm-up (only meaningful for runs longer than about 15 min).
- **Frames:** `frames.p95FrameGapMs` < 100 and `frames.stallsOver250Ms` = 0 while you interact (§17).

On Windows the runner stops the app with `Process.destroy()` (TerminateProcess), so the shutdown hook does not run: the final `report.json` is the last periodic write (at most 10 s old). A write that fails (for example while another process has the file open) is logged and retried 10 s later.
