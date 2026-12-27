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

## Triage of the 90 survivors (filtered run)

Correction: the first version of this file said the `RowIndex.kt:43` survivor was the last-row bound in `rowText`. PIT's line numbers are exact; line 43 is `to > from` before the LF check, and the mutant is killed by calling `rowText` on an empty payload.

### RowIndex (11 survived, 1 no coverage): strengthened

New and tightened tests in `RowIndexTest`: empty payload, gutter mode for one row vs. one wrapped line vs. several lines, `firstRowOfLine` on wrapped lines and past the last line, CRLF not counting as a code point, a lone trailing CR, polling for cancellation once per 64 KiB, and an exact call count in the cancellation test.

Re-run (same setup, 4 min 4 s): RowIndex now has 77 killed, 5 timed out, 4 survived, 0 no coverage. The package went from 79 % to 80 % (509/634), test strength from 85 % to 86 %. The 4 left are equivalent:

| Line | Mutant | Why it can't change behavior |
| --- | --- | --- |
| 25 `rowOf` | `it >= 0` to `it > 0` | Only differs at index 0, where the `else` branch also yields `maxOf(0, -0 - 2) = 0`. |
| 58 `build` | initial capacity `+ 16` to `- 16` | `maxOf(16, …)` keeps it positive and the array grows on demand; only allocation changes. |
| 84 `build` | `i % 65536` to `i * 65536` | `i * 65536` overflows to 0 exactly when `i` is a multiple of 65536, so the poll points are the same. |
| 94 `build` | `++codePoints > widest` to `>=` | Assigns the same value when equal. |

### The other 79 survivors

| Category | Count | Where | What to do |
| --- | ---: | --- | --- |
| Kotlin noise the free filter misses | 8 | `Intrinsics.checkNotNull` from `!!` and inlined lambdas (PayloadCodec 106, JsonStreamFormatter 67, PayloadFiles 61, 73, 76, 133); `closeFinally` on in-memory parsers (JsonStreamFormatter 59, JsonValidation 27) | Ignore, or try Arcmutate's filter. |
| Equivalent | 7 | Token counters `++` to `--`, only compared for equality (PayloadJobs 69, 142, 156); canonical-Base64 check when there's no padding (PayloadCodec 103); buffer growth rate, `read` returning 0, copy when already full (PayloadFiles 90, 103, 109) | Ignore. |
| Cancellation not observed | 17 | Poll cadence (PayloadSearch 28, 30; JsonStreamFormatter 66; JsonValidation 53); `ensureActive` while loading or saving (PayloadFiles 64, 70, 87); jobs' `isActive` forced true and removed `cancel()` calls (PayloadJobs 71, 73, 77, 113, 117, 146, 154, 171) | Weak tests. The poll-cadence ones need the same kind of call-count test RowIndex got; the PayloadJobs ones need a test that a superseded job stops. |
| Boundary or edge case never tested | 18 | `maxBytes = 0`, tab or CR as whitespace, the Base64 and text editor limits (PayloadCodec 40, 41, 48, 74); case folding of `A` and `Z` (PayloadSearch 48); exactly at the size or output budget (JsonStreamFormatter 56, 145); block lookups at a block's first or last line (JsonBlocks 40, 47; JsonFolds 93, 107); single-line wrap threshold (RowWrap 14 ×2); byte-offset gutter threshold (PayloadJobs 241); a file that grows past its announced size, including a grown file whose next byte is `0x00` and one that grows past `maxBytes` (PayloadFiles 94, 97 ×2, 99) | Missing tests. The PayloadFiles ones matter most. The code is correct, but if `extra < 0` regressed to `extra <= 0`, a file that grows with a `0x00` byte would be cut short and no test would notice. |
| Weak assertions on state | 29 | Transient-memory lease accounting is never checked (PayloadFiles 82, 110, 111, 142, 145); input and output streams being closed (PayloadFiles 47, 61); selection-revision update, search `Running` state, `find` starting a search, debounce, rewrap on width change, cancellation counter, `looksLikeJson` negative case (PayloadJobs 85, 97, 134, 143, 150, 168 ×3, 254); `Loading.selectionRevision` (PayloadView 23); the fold-everything-inside reset and fold row width (JsonFolds 17 ×5, 81); empty vs. truncated JSON messages and the error offset (JsonValidation 31, 43, 50); the memory estimate (JsonBlocks 22 ×3) | Weak tests. PayloadFiles and PayloadJobs carry most of them. |

Some of these may be killed by tests in other packages (see limits). Of 90 survivors, about 19 (21 %) are noise or equivalent; the other 71 point at tests that are missing or don't check enough.

## Limits of this run

- Only the `payload` tests ran against `payload` code. Tests in other packages that also exercise this code (for example `ui/publish`) were not counted, so some survivors may be killed elsewhere.
- PayloadJobs has 49 timed-out mutants. PIT counts a timeout as killed. Most are probably mutants that break a loop or a wait, but that wasn't checked one by one.
- One run each. The plugin's author reports about 1 % flips between identical runs.
- Gradle prints a deprecation warning that the research notes trace to gradle-pitest-plugin 1.19.0 ([#406](https://github.com/szpak/gradle-pitest-plugin/issues/406)).

## Which tests count (D52 setup)

After the user chose on-demand runs plus a scheduled OneDev job (D52), the `pitest` task counts tests from every package, not just the mutated one. Same machine, `-PpitestPackages=payload`, 4 test JVMs, RowIndex tests from above included:

| Tests counted | Tests | Score | Test strength | No coverage | Minion memory errors | Time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `payload` only (spike setup) | 153 | 80 % (509/634) | 86 % | 42 | 0 | 4 min 4 s |
| Every package, Compose UI tests included | 1,880 | 82 % (517/634) | 86 % | 32 | 12 | 15 min 50 s |
| Every package except `ui` (D52 setup, test JVMs `-Xmx512m`) | 1,196 | 81 % (513/634) | 86 % | 36 | 0 | 6 min 40 s |

The UI tests add 4 killed mutants for more than twice the time. Mutants that hang make PIT restart the test JVM, which restarts Compose too, and some of those runs ran out of memory. So D52 leaves them out. The 69 timeouts in the D52 run are mutants that hang a test, mostly in PayloadJobs (54); PIT counts them as killed.

The scheduled job's memory use (two test JVMs at 512 MB, PIT's process at 256 MB, next to Gradle in a 2 GB container) has not been measured; its first OneDev run will show it.

## Open decisions (the user's)

- Settled in D52 (2026-12-25): PIT on demand plus a scheduled OneDev job, out of `check`, with the free Kotlin filter.
- Still open: Arcmutate's Kotlin plugin under an open-source licence, and a score threshold that fails the scheduled job when a package's score drops.

## Full run and the OneDev job (2026-12-27)

The scheduled OneDev job (D52) ran once, on `92c3b57`. On the server (2 cores, 7.8 GB RAM, 4 GB in use and 2.1 GB in swap with no job running) it drove the load to 15–25. Computing coverage took 121 s there; the step was then stopped from outside after 55 minutes, still running mutants, with 58 test JVMs restarted after timeouts. The build spec allowed 4 hours; the cause of the stop was not found.

Two full runs on the desktop (Windows 11, `./gradlew pitest`, defaults: every package without Compose UI code, 4 test JVMs):

| Run | Mutants | Killed | Timed out | Survived | No coverage | Score | Test strength | Coverage | Total |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 4,368 | 3,101 | 188 | 630 | 449 | 75 % | 84 % | 38 s | 36 min 34 s |
| 2 | 4,368 | | 200 | | | 75 % | | | 40 min 15 s |

Coverage took 121 s on the server against 38 s here, about 3.2× as long, and the job ran 2 test JVMs instead of 4, so a full run there would take an estimated 3.5–4.5 hours. A verbose run that would have split the time by package and measured the timeouts' share was stopped after one minute for lack of memory on the desktop; those numbers are missing.

Run 1 by package:

| Package | Mutants | Killed | Timed out | Survived | No coverage |
| --- | ---: | ---: | ---: | ---: | ---: |
| publisher | 831 | 589 | 27 | 137 | 78 |
| runtime | 798 | 625 | 18 | 108 | 47 |
| payload | 634 | 445 | 70 | 85 | 34 |
| mqtt | 545 | 277 | 0 | 61 | 207 |
| profiles | 346 | 307 | 3 | 32 | 4 |
| export | 265 | 215 | 3 | 29 | 18 |
| workspace | 224 | 143 | 23 | 30 | 28 |
| compare | 213 | 123 | 40 | 46 | 4 |
| diag | 150 | 96 | 3 | 46 | 5 |
| core | 129 | 109 | 1 | 14 | 5 |
| tls | 112 | 83 | 0 | 16 | 13 |
| update | 92 | 72 | 0 | 15 | 5 |
| tour | 29 | 17 | 0 | 11 | 1 |

Half of the timeouts are in the coroutine job classes: `PayloadJobs` 55 (`compute`, the rewrap and search coroutines) and `CompareJobs` 39 (`compute`, `diff`). Each timeout restarts a test JVM. Most of `mqtt` is covered only by integration tests, which PIT leaves out (207 mutants without coverage).

Outcome (D54): PIT runs only locally, for the packages a change touches; the OneDev job was removed.
