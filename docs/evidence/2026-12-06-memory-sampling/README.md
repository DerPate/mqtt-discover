# Resident-memory sampling off the state-owner thread

Windows 11, December 6, 2026, 24 logical CPUs. Tests ran on the project's JDK 25 toolchain with Gradle's default test worker (G1, `-Xmx512m`); Gradle itself ran on Temurin 21. HiveMQ CE 2026.5 in Docker through Testcontainers.

## Symptom

`TreeIT` (250 topics, 500 msg/s for 20 s) failed intermittently on Windows with "longest gap between revisions 303 ms", 305, 309 and 313 ms in other runs. The test allows 300 ms; the UI bridge flushes every 250 ms.

## Cause

`UiBridge.build()` ran on the state-owner thread and called `ProcessMemory.residentBytes()` (OSHI, D11) once per second, after taking the revision's handoff timestamp. On Windows that read is slow. Measured in isolation, 30 consecutive calls on an idle machine:

| Call | Time |
| --- | ---: |
| first (OSHI initialization) | 1,938 ms |
| 2nd to 4th | 46, 23, 20 ms |
| steady median | 12.8 ms |
| steady max | 21.2 ms |

While the read ran, the state-owner thread could neither publish the revision nor apply ingress. With several workspaces open, the others also waited on the `@Synchronized` sampler.

## Measurements

An instrumented copy of `TreeIT` recorded for each revision when it was handed off (`handoffNanos`, inside `build()`), when the test's collector saw it, the ingress queue length and the GC pauses in between. Four runs per condition; steady state skips the first two revisions.

| Condition | Longest gap | Revisions seen more than 5 ms after handoff | Longest handoff-to-seen lag | Peak queued messages |
| --- | ---: | ---: | ---: | ---: |
| Before: OSHI read on the state-owner thread | 296, 289, 291, 305 ms | 18 of 74 in every run | 38 to 54 ms | 19 to 30 |
| Experiment: sampling replaced by `{ null }` | 252 ms in all four | 0 | 0 ms | 1 to 2 |
| After: background sampler (this change) | 252, 253, 252, 252 ms | 0 | 0 ms | 0 to 1 |

The late revisions before the change were exactly every fourth one, once a second, matching the sampling interval. GC pauses stayed at or below 5 ms per gap, no revision was skipped, and the producer period (handoff to handoff) held at a median of 251 ms in every condition.

`TreeIT` itself after the change: five isolated runs passed with a longest gap of 252, 254, 252, 252 and 252 ms; in the full `integrationTest` suite (45 tests, all passed) it reported 253 ms.

Raw probe output is in `runs/before`, `runs/sampling-off` and `runs/after`: one line per revision with the consumer gap, producer gap, delivery lag, processed and queued counts and GC time in that gap, followed by the GC events.

## Change

`ProcessMemorySampler` now reads resident memory once per second on its own coroutine on `Dispatchers.IO`, started with `AppGraph`, and publishes the value through a volatile field. `UiBridge.build()` and `DiagnosticsReport` only read that field, so the state-owner thread makes no OS call and the diagnostics report no longer makes a second OSHI read per second.

## Reproduce

```powershell
.\gradlew.bat integrationTest --tests 'app.mqttdiscover.TreeIT' --rerun
```

`build/test-results/integrationTest/TEST-app.mqttdiscover.TreeIT.xml` contains the line `TreeIT: sent=… revisions=… maxGap=…ms`. The instrumented probe was a temporary copy of `TreeIT` and is not part of the repository.
