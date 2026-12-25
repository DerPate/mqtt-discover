---
type: testing
title: Mutation testing (PIT)
description: How PIT mutation testing is set up (D52) — the pitest Gradle task run on demand per package and weekly in OneDev, which tests count, the Kotlin filter, memory settings, and what the payload spike found.
tags: [testing, mutation-testing, pitest, ci, quality]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-c3d51c963bfe14d8abbc6545
    resource: repo://.onedev-buildspec.yml
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-390617a9176b4ae2e443932e
    resource: repo://docs/evidence/mutation-testing-spike-2026-12-25.md
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Mutation testing (PIT)

Decision D52 (2026-12-25) adds mutation testing with PIT to check how much the unit tests actually verify, not only which lines they run. The tool survey is `docs/research/2026-12-25-mutation-testing-tools.md`; the spike on the `payload` package and the measurements of the final setup are in `docs/evidence/mutation-testing-spike-2026-12-25.md`.

## Setup

`build.gradle.kts` applies the Gradle plugin `info.solidsoft.pitest` 1.19.0 with PIT 1.31.1 and `pitest-junit5-plugin` 1.2.3 (versions in `gradle/libs.versions.toml`). JUnit Jupiter 6 works with that plugin without extra configuration, which was the main open risk. The free Kotlin filter `io.github.dan323:pitest-kotlin-plugin` 0.4.0 is on the `pitest` configuration: in the spike it removed 114 mutants in generated code (coroutine `invokeSuspend` bodies, `Intrinsics` null checks, `Result.throwOnFailure`), 62 of which had survived.

| Setting | Value | Why |
| --- | --- | --- |
| `targetClasses` | `app.mqttdiscover.<pkg>.*` for every package without Compose UI code (`compare`, `core`, `diag`, `export`, `mqtt`, `payload`, `profiles`, `publisher`, `runtime`, `tls`, `tour`, `update`, `workspace`), or `-PpitestPackages=a,b` | Mutating Compose UI code isn't useful |
| `targetTests` | `app.mqttdiscover.*`, excluding `app.mqttdiscover.ui.*` and the `integration` tag | Tests from other packages count, so code tested from elsewhere isn't reported as untested; UI tests made a payload run take 16 min instead of about 7 and caused memory errors when hanging mutants restarted Compose |
| `threads` | 4, or `-PpitestThreads=N` | — |
| Heaps | PIT's main process `-Xmx256m`, each test JVM `-Xmx512m` | Fits the OneDev job's 2 GB container next to Gradle with two threads |
| Test JVM properties | the LogManager property, `perf.budgetFactor=10`, the expected app and HiveMQ versions | PIT's JVMs don't inherit the `test` task's system properties; mutants run slower, so wall-clock budgets get headroom |
| Reports | HTML and XML in `build/reports/pitest` (not timestamped) | — |

`pitest` is **not part of `check`** and has **no score threshold**: survivors are triaged, not gated.

## How it runs

- **On demand.** `./gradlew pitest -PpitestPackages=payload` for the packages being worked on; open `build/reports/pitest/index.html`.
- **Weekly in OneDev.** The "Mutation testing" job runs `pitest -PpitestThreads=2` over all default packages on Sunday at 02:00 (the schedule was Claude's pick and can change) and publishes the HTML report as a job report (see [Release and CI](../operations/release-and-ci.md)). Its memory use in the container had not been measured when it was added.

## What the spike found

On `payload` with the filter: 634 mutants, mutation score 79 % and test strength 85 % at 95 % line coverage, in about 4 minutes. Of 90 survivors, about 19 were noise or equivalent mutants. The other 71 pointed at missing tests or weak assertions, mostly in `PayloadFiles` (transient-memory lease accounting, a file that grows past its announced size) and `PayloadJobs` (a superseded job stopping, search state, rewrap). `RowIndex` survivors were fixed in the spike by new `RowIndexTest` cases (empty payload, gutter modes, `firstRowOfLine` on wrapped lines, CRLF, cancellation polling once per 64 KiB); its 4 remaining survivors are documented as equivalent.

With the final D52 test selection (every package except `ui`, 1,196 tests) the payload score is 81 % (513/634) in 6 min 40 s. Including the UI tests reached 82 % but took 15 min 50 s with 12 memory errors. PIT counts mutants that hang a test (69 here, mostly in `PayloadJobs`) as killed.

The spike's evidence file triages the remaining survivors by category. One of them is a missing test rather than a bug: if `PayloadFiles` regressed from `extra < 0` to `extra <= 0`, a file that grows with a `0x00` byte would be cut short.

## Open

Left to the user (D52): Arcmutate's Kotlin plugin under an open-source licence, and a score threshold that fails the scheduled job when a package's score drops.

## Related pages

- [Test strategy](test-strategy.md)
- [Release and CI](../operations/release-and-ci.md)
- [JSON folding and wrap to width](../payload/json-folding-and-wrap.md)
