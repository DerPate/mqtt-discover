# Mutation testing spike: `payload` package (2026-12-25)

Branch `spike/pitest-payload`, based on `main` at `5e1b5bb`. The tool survey behind the choices is in `docs/research/2026-12-25-mutation-testing-tools.md`.

## Question

Does PIT run on this build (Kotlin 2.4.21, JUnit Jupiter 6.1.3, Gradle 9.8.2, JDK 25), and what does it say about the unit tests of one package?

## Setup

- `info.solidsoft.pitest` 1.19.0, PIT 1.31.1, `pitest-junit5-plugin` 1.2.3.
- Kotlin filter: `io.github.dan323:pitest-kotlin-plugin` 0.4.0 (free, Apache-2.0). Arcmutate's Kotlin plugin was not tried; it needs a licence.
- Default mutators. `targetClasses` and `targetTests` are both `app.mqttdiscover.payload.*`. `threads = 4`, `-Dperf.budgetFactor=10`.
- Windows 11, Gradle and the test JVMs on Temurin 25.0.5.
- Command: `./gradlew pitest`. Report: `build/reports/pitest/index.html`.

## Results

JUnit 6 works: PIT found and ran 153 tests and no extra configuration was needed (`addJUnitPlatformLauncher` left at its default). This answers the main open risk in the research notes ([pitest-junit5-plugin#113](https://github.com/pitest/pitest-junit5-plugin/issues/113)).

| Run | Mutants | Killed (incl. timed out) | Survived | No coverage | Mutation score | Test strength | Time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| With Kotlin filter | 634 | 501 (430 + 71) | 90 | 43 | 79 % | 85 % | 4 min 10 s |
| Without Kotlin filter | 748 | 533 (444 + 89) | 153 | 62 | 71 % | 78 % | 5 min 0 s |

Line coverage of the mutated classes is 95 % (696/729) in both runs. "Test strength" leaves out mutants on lines no test runs.

The filter removed 114 mutants. Matching the two reports by file, line, method and description finds 112 of them (a few share all four). 62 of those had survived, which is 40 % of the unfiltered survivors. They sat in coroutine `invokeSuspend` bodies (49), `Intrinsics` null checks (27) and `Result.throwOnFailure` or other generated code (36). About 10 noise survivors remain with the filter on: removed `Intrinsics.checkNotNull` calls (from `!!`) and `closeFinally` calls (from `use {}`).

Survivors by class (filtered run):

| Class | Killed | Timed out | Survived | No coverage |
| --- | ---: | ---: | ---: | ---: |
| PayloadFiles | 34 | 3 | 21 | 3 |
| PayloadJobs | 29 | 49 | 19 | 8 |
| RowIndex | 68 | 6 | 11 | 1 |
| PayloadCodec | 52 | 0 | 6 | 0 |
| JsonStreamFormatter | 41 | 1 | 6 | 7 |
| JsonValidation | 11 | 0 | 6 | 3 |
| JsonBlocks, JsonFolds, PayloadSearch, FoldedRows, RowWrap, others | | | 21 | |

## Sample findings (not yet triaged)

- `RowIndex.kt:43`, `rowText`: `row + 1 < rowStarts.size` changed to `<=` survives. That mutant reads past the end of `rowStarts` on the last row, so no payload test reads the last row's text.
- `RowIndex.kt:22`, `gutter`: `rowCount > 1` changed to `>= 1` survives; the one-line, one-row case is never checked.
- `PayloadCodec.kt:40`, `exceedsEditorBounds`: forcing `false` for text encodings survives in the payload tests. `PublisherController` calls this function too, so tests in `ui/publish` may cover it (see limits).
- `PayloadFiles.read` and `PayloadJobs`: several boundary and removed-call mutants survive around leases, cancellation and `MutableStateFlow` updates.

## Limits of this run

- Only the `payload` tests ran against `payload` code. Tests in other packages that also exercise this code (for example `ui/publish`) were not counted, so some survivors may be killed elsewhere.
- PayloadJobs has 49 timed-out mutants. PIT counts a timeout as killed. Most are probably mutants that break a loop or a wait, but that wasn't checked one by one.
- One run each. The plugin's author reports about 1 % flips between identical runs.
- Gradle prints a deprecation warning that the research notes trace to gradle-pitest-plugin 1.19.0 ([#406](https://github.com/szpak/gradle-pitest-plugin/issues/406)).

## Open decisions (the user's)

- Whether to adopt PIT, which Kotlin filter to use (free dan323 or Arcmutate's open-source licence), and the scope (packages, whether to include tests from all packages). Record the outcome in the master plan's decision log.
- Whether `pitest` stays out of `check` (as in this spike) and runs on demand or nightly in OneDev.
