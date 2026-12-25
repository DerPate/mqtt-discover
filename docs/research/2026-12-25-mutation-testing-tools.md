# Mutation testing tools for Kotlin/JVM: research notes

Accessed: 2026-12-25. Every fact below is linked to the source it comes from: an official doc, a repository, a release page, a Maven Central or Gradle Plugin Portal listing, an issue, or a paper. Release dates and last-push dates come from the GitHub REST API (`/repos/{owner}/{repo}`, `/releases`) and from `maven-metadata.xml` on Maven Central and the Gradle Plugin Portal, all read on the access date. Anything I couldn't confirm at a primary source is marked **unverified**. Statements marked **inference** are my own reasoning, not something a source says.

Project context, measured in this repository: about 972 `@Test` methods in `src/test`; 196 Kotlin files (about 19,900 lines) in `src/main`, 47 of which contain `@Composable` and about 30 of which use coroutines. The toolchain is JDK 25 (`javaVersion = 25`, `build.gradle.kts`), with Gradle 9.8.2, Kotlin 2.4.21, JUnit 6.1.3 and Compose Multiplatform 1.12.2.

## 1. Summary and recommendation

**PIT is the only mature, maintained mutation engine for Kotlin/JVM, but you don't have to use it alone.** Around it you can choose a commercial or a free Kotlin filter plugin, an extreme-mutation engine, and several new Kotlin compiler-plugin (K2 IR) tools. Of those IR tools, one (mutakt) is published and explicitly targets Kotlin 2.4.21 with JUnit 6.1.3.

| Need | Best option today | Why |
|---|---|---|
| Baseline engine | **PIT 1.31.1** + **pitest-junit5-plugin 1.2.3** + **gradle-pitest-plugin 1.19.0** | Actively released (1.31.1 on 2026-12-21). Apache-2.0. The only mature JVM engine with coverage-based test selection. |
| Removing Kotlin junk mutants (PIT has only a line-0 filter) | **Arcmutate Kotlin plugin** (commercial, free licences for open source) or **dan323/pitest-kotlin-plugin 0.4.0** (free, Apache-2.0, but 6 weeks old) | PIT alone filters only mutants on line 0 of `.kt` files. |
| A cheap first pass over all ~1k tests | **Descartes** (extreme mutation, finds "pseudo-tested" methods) or Arcmutate's extreme mode | Produces far fewer mutants; a coarse indicator of tests that execute code without checking it. |
| Diff-based (changed-code-only) runs, Google style | **Arcmutate git plugin** (`+git`). The open-source alternatives are PIT history files or a self-built `targetClasses` filter computed from `git diff`. | PIT removed its own SCM goal in 1.18.0. Arcmutate's pull-request integrations cover GitHub, GitLab, Bitbucket and Azure DevOps only, **not OneDev**. |
| A second opinion that mutates Kotlin rather than bytecode | **mutakt 0.2.1** (K2 compiler plugin, on Maven Central) | Its README example is literally Kotlin 2.4.21 + JUnit BOM 6.1.3. It's very new (v0.2.1 on 2026-12-03), one author, 0 stars. |

Suggested order:

1. Spike PIT + the JUnit 5 plugin on one non-UI package and confirm it works with JUnit 6.1.3. Section 4 has the known pitfalls: JUnit 6, the JVM version, Gradle 9 deprecation warnings.
2. Add a Kotlin filter plugin: apply for an Arcmutate open-source licence (the repository is public and BSD-3-Clause), or try the free dan323 plugin.
3. Run Descartes or Arcmutate's extreme mode over the whole codebase for a cheap pseudo-tested-method map. Then run fine-grained PIT on the core packages: ingress, topic index, ledger, payload.
4. Optionally, compare a package with mutakt to measure how much of PIT's survivor list is compiler noise.

Adding a build plugin is a behavior and tooling decision. Per `AGENTS.md`, it belongs in the master plan's decision log.

## 2. Comparison table

| Tool | Mutates | Kotlin quality | JUnit 5/6 | Gradle | Diff / incremental | Reports | Licence / cost | Latest release / activity | Maturity |
|---|---|---|---|---|---|---|---|---|---|
| [PIT](https://github.com/hcoles/pitest) | JVM bytecode ([basic concepts](https://pitest.org/quickstart/basic_concepts/)) | Weak by itself: one filter, line 0 of `.kt` ([`KotlinFilter.java`](https://github.com/hcoles/pitest/blob/master/pitest-entry/src/main/java/org/pitest/mutationtest/build/intercept/kotlin/KotlinFilter.java)) | Via pitest-junit5-plugin; JUnit 6 not officially supported (see §4) | gradle-pitest-plugin | History files (experimental) ([docs](https://pitest.org/quickstart/incremental_analysis/)); SCM goal removed in 1.18.0 ([release](https://github.com/hcoles/pitest/releases/tag/1.18.0)) | HTML, XML, CSV ([CLI docs](https://pitest.org/quickstart/commandline/)) | Apache-2.0, free | 1.31.1, 2026-12-21 ([releases](https://github.com/hcoles/pitest/releases)) | Mature, ~1.9k stars |
| [pitest-junit5-plugin](https://github.com/pitest/pitest-junit5-plugin) | (test runner adapter) | n/a | JUnit Platform; no JUnit 6 statement | via `junit5PluginVersion` | n/a | n/a | Apache-2.0 | 1.2.3 on Central, published 2025-05-20 ([metadata](https://repo1.maven.org/maven2/org/pitest/pitest-junit5-plugin/maven-metadata.xml)); last push 2025-05-22 | Mature but quiet |
| [gradle-pitest-plugin](https://github.com/szpak/gradle-pitest-plugin) | (build integration) | n/a | Auto-adds `junit-platform-launcher` | Kotlin DSL documented; min Gradle 8.4, tested to 9.0 ([changelog](https://github.com/szpak/gradle-pitest-plugin/blob/master/CHANGELOG.md)) | `historyInputLocation` etc. | Aggregate report task | Apache-2.0 ([LICENSE-2.0.txt](https://github.com/szpak/gradle-pitest-plugin/blob/master/LICENSE-2.0.txt)) | 1.19.0, 2026-03-29 ([portal metadata](https://plugins.gradle.org/m2/info/solidsoft/pitest/info.solidsoft.pitest.gradle.plugin/maven-metadata.xml)); 1.20.0 unreleased | Mature |
| [Arcmutate](https://www.arcmutate.com/) (Kotlin, Base, Git plugins) | Bytecode (PIT plugins) | Strong: filters for coroutines, intrinsics, inline functions, `when`, `lateinit`, … ([docs](https://docs.arcmutate.com/docs/kotlin.html)) | Through PIT; "accelerator" plugin for JUnit 5 ([perf docs](https://docs.arcmutate.com/docs/performance.html)) | Yes (`pitest` configuration) | `+git` / `+git_test` / `+git_mixed`, better history (`+arcmutate_history`) ([git](https://docs.arcmutate.com/docs/git-integration.html), [history](https://docs.arcmutate.com/docs/history.html)) | PIT reports + PR comments (GitHub/GitLab/Bitbucket/Azure) | Commercial EULA; Base $8, Pro $12 per user/month; free OSS licences ([home page](https://www.arcmutate.com/)) | Kotlin plugin 1.5.2, Central updated 2026-10-26 ([metadata](https://repo1.maven.org/maven2/com/arcmutate/pitest-kotlin-plugin/maven-metadata.xml)) | Commercial, by PIT's author |
| [dan323/pitest-kotlin-plugin](https://github.com/dan323/pitest-kotlin-plugin) | Bytecode (PIT plugin) | Filters inline stdlib, intrinsics, coroutines, `Unit` returns, `when`; adds elvis/safe-call/stdlib-swap mutators | Through PIT | Yes | n/a | PIT reports | Apache-2.0, free | v0.4.0, 2026-11-20 ([releases](https://github.com/dan323/pitest-kotlin-plugin/releases)); repo created 2026-11-14 | New, 3 stars |
| [Descartes](https://github.com/STAMP-project/pitest-descartes) | Bytecode, extreme (whole method body) | No Kotlin statement | Through PIT | `mutationEngine = "descartes"` (property in [extension](https://github.com/szpak/gradle-pitest-plugin/blob/master/src/main/groovy/info/solidsoft/gradle/pitest/PitestPluginExtension.groovy)) | n/a | PIT formats + JSON, METHOD, ISSUES ([docs](https://stamp-project.github.io/pitest-descartes/output-formats.html)) | LGPL-3.0 | 1.3.4, 2025-09-19 ([releases](https://github.com/STAMP-project/pitest-descartes/releases)); last push 2026-09-29 | Research tool, maintained |
| [mutakt](https://github.com/Na2te/mutakt) | Kotlin compiler plugin | Source-level by design | "JUnit 5/6, Kotest, JUnit 4 and TestNG"; Java 17+ for JUnit 6 (README) | Gradle 8.3+ | (not documented in README) | TSV report (`report.tsv`) | Apache-2.0 | v0.2.1, 2026-12-03 ([Central](https://repo1.maven.org/maven2/io/github/na2te/mutakt/io.github.na2te.mutakt.gradle.plugin/maven-metadata.xml)) | Very new, 0 stars |
| [mutflow](https://github.com/anschnapp/mutflow) | K2 compiler plugin, mutation schemata | Kotlin IR | `mutflow-junit6`, `mutflow-junit4` | Gradle plugin | n/a (per-test-class verdicts) | Console/test failures | Apache-2.0 | 1.9.0 on Central, 2026-12-07 ([metadata](https://repo1.maven.org/maven2/io/github/anschnapp/mutflow/mutflow-gradle-plugin/maven-metadata.xml)); **1.7.1 is the last for Kotlin 2.4** | Young, 44 stars; requires test edits |
| [krispr](https://github.com/timusus/krispr) | K2 IR before lowering | Avoids compiler-generated code by design | JUnit 4 / JUnit Platform | Composite build only | Diff mode (`-Pkrispr.diffBase`) | (see docs) | Apache-2.0 | No release; "prototype, version 0.1"; created 2026-09-29 | Prototype |
| [komust](https://github.com/MihaFriskovec/komust) | K2 IR | IR-level | JUnit Platform | Composite build / mavenLocal | Git diff is the default scope | `survivors.json`, `report.json` | No SPDX licence detected by GitHub (NOASSERTION) | Unpublished 0.1.0-SNAPSHOT; "Alpha evaluation prerelease"; pinned to Kotlin 2.4.0 | Alpha |
| [kaputt](https://github.com/JohannesPtaszyk/kaputt) | Kotlin IR (KMP) | IR-level, skips generated code | via Gradle test tasks | Composite build "until artifacts are published" | n/a | HTML, PIT XML, SARIF, Stryker JSON | Apache-2.0 | No release; tracks Kotlin 2.4.x; "Windows is untested" | Prototype |
| [Mutant Kraken](https://github.com/JosueMolinaMorales/mutant-kraken) | Kotlin source files (Rust tool), runs `gradlew test` per mutant | Source-level | Any (it reads Gradle XML results) | Shells out to Gradle | n/a | HTML, CSV, JSON | MIT | v0.2.0, 2026-12-21 | "Beta and is not ready for production use" |
| [pitest/pitest-kotlin](https://github.com/pitest/pitest-kotlin) | PIT plugin | — | — | — | — | — | Apache-2.0 | **Archived**; README says not maintained, points to Arcmutate | Dead |

Not applicable to Kotlin (details in §3.7): Major, LittleDarwin, muJava, Javalanche, Jumble, Stryker.

## 3. Per-tool details

### 3.1 PIT (pitest)

- **What it mutates:** compiled bytecode. It needs line-number and source-file debug information, and runs a line-coverage pass first so that each mutant is challenged only by the tests that cover it ([basic concepts](https://pitest.org/quickstart/basic_concepts/)). The same page lists the mutant statuses: killed, survived, no coverage, timed out, memory error, run error, non viable.
- **Releases:** 1.31.1 (2026-12-21), 1.31.0 (2026-12-14), 1.30.2 (2026-11-05), 1.30.1 (2026-10-14) ([releases](https://github.com/hcoles/pitest/releases); dates from the GitHub API). In 1.31.0, "Java 17 is now the minimum runtime version"; bytecode from older versions is still supported. 1.30.1 upgraded ASM to 9.11. 1.25.8 fixed the BigDecimal/BigInteger mutators for Java 25 ([1.25.8 notes](https://github.com/hcoles/pitest/releases/tag/1.25.8)). Licence Apache-2.0 ([repo](https://github.com/hcoles/pitest)).
- **Mutator sets** ([mutators page](https://pitest.org/quickstart/mutators/)):
  - `DEFAULTS`: conditionals boundary, increments, invert negatives, math, negate conditionals, void method calls, and the empty, false, true, null and primitive returns.
  - `STRONGER`: `DEFAULTS` plus remove conditionals (EQUAL_ELSE only) and experimental switch.
  - `ALL`: every mutator, including the experimental research operators AOR, AOD, CRCR, OBBN, ROR and UOI.
  - The page notes that "additional operators are available from arcmutate.com".
- **Kotlin support in core:** PIT has one Kotlin filter, `FKOTLIN`, on by default. Its source says: "Quick dirty hack … assume that anything on line 0 of a kotlin class is autogenerated" ([KotlinFilter.java](https://github.com/hcoles/pitest/blob/master/pitest-entry/src/main/java/org/pitest/mutationtest/build/intercept/kotlin/KotlinFilter.java), [factory](https://github.com/hcoles/pitest/blob/master/pitest-entry/src/main/java/org/pitest/mutationtest/build/intercept/kotlin/KotlinFilterFactory.java)). Other generic filters help:
  - Since 1.2.1, methods or classes annotated with annotations named `Generated`, `CoverageIgnore` or `DoNotMutate` are skipped ([1.2.1 notes](https://github.com/hcoles/pitest/releases/tag/pitest-parent-1.2.1)).
  - Logging calls are filtered (`FLOGCALL`, [basic concepts](https://pitest.org/quickstart/basic_concepts/)).
  - Other filters cover enum switch junk ([1.8.1](https://github.com/hcoles/pitest/releases/tag/1.8.1), [1.25.9](https://github.com/hcoles/pitest/releases/tag/1.25.9)), `Objects.requireNonNull` ([1.4.10](https://github.com/hcoles/pitest/releases/tag/pitest-parent-1.4.10)) and JSpecify ([1.30.2](https://github.com/hcoles/pitest/releases/tag/1.30.2)).
  - Nothing in core handles Kotlin intrinsics, coroutine state machines or inline functions.
- **Diff-based mode:** the Maven `scmMutationCoverage` goal was deprecated ([1.17.1](https://github.com/hcoles/pitest/releases/tag/1.17.1)) and "fully removed" in [1.18.0](https://github.com/hcoles/pitest/releases/tag/1.18.0). The current `pitest-maven` source has no SCM mojo (repository tree, master). Open-source PIT therefore has no git-diff mode; you narrow a run with `targetClasses`/`targetTests` yourself.
- **Incremental analysis:** experimental history files (`historyInputLocation`, `historyOutputLocation`, `withHistory`). The docs say the dependency assumption is "currently **unproven**" and that most optimisations "introduce some potential for error" ([incremental analysis](https://pitest.org/quickstart/incremental_analysis/)).
- **Thresholds:**
  - `mutationThreshold` is a percentage of killed over all mutants.
  - `testStrengthThreshold` is killed / (killed + survived), excluding no-coverage mutants.
  - `thresholdPrecision` allows decimal thresholds. Without it, integer rounding is a "blind spot" ([command line docs](https://pitest.org/quickstart/commandline/)).

### 3.2 pitest-junit5-plugin and JUnit 6

- **Versions:** 1.2.3 is the latest on Maven Central ([metadata](https://repo1.maven.org/maven2/org/pitest/pitest-junit5-plugin/maven-metadata.xml), updated 2025-05-20). Per the README it needs pitest 1.19.4 or later and "adds support for Quarkus 3.22.x". The README's compatibility table stops at Platform 1.9.2 / Jupiter 5.9.2 and doesn't mention JUnit 6 ([repo](https://github.com/pitest/pitest-junit5-plugin)).
- **Build file:** the plugin declares `junit-platform-launcher` (1.9.2) with `provided` scope ([pom.xml](https://github.com/pitest/pitest-junit5-plugin/blob/master/pom.xml)). **Inference:** the launcher on the test classpath is the one used at run time, rather than a shaded copy.
- **Issue [#113](https://github.com/pitest/pitest-junit5-plugin/issues/113)**, "Support JUnit Platform 6.0.x", open since 2026-04-12:
  - The reporter saw 0 % coverage and 0 tests run with Spring Boot 4 / JUnit 6.0.3.
  - The maintainer asked for a minimal reproducer.
  - The linked PR [#114](https://github.com/pitest/pitest-junit5-plugin/pull/114), which bumps to 6.0.3, was closed unmerged on 2026-04-27. The maintainer had asked whether it was LLM-generated and verified by a human.
  - On 2026-10-26 a user reported that a spike **worked** with `info.solidsoft.pitest` 1.19.0, `pitestVersion = "1.30.1"`, `junit5PluginVersion = "1.2.3"` and the JUnit BOM 6.1.3, the same JUnit version as this project.
  - The Gradle plugin maintainer suggested `addJUnitPlatformLauncher = false`, keeping the launcher declared by hand, as a workaround for a related launcher-version bug ([comment](https://github.com/pitest/pitest-junit5-plugin/issues/113)).
- **PIT core:** since 1.14.0, PIT plus junit5-plugin 1.2.0 "will now automatically select a version of junit-platform-launcher which is compatible" for Maven users. Gradle users may still need to add the launcher by hand ([1.14.0 notes](https://github.com/hcoles/pitest/releases/tag/1.14.0)).

### 3.3 gradle-pitest-plugin (`info.solidsoft.pitest`)

- **Releases:** the latest on the Gradle Plugin Portal is **1.19.0**, released 2026-03-29 ([portal metadata](https://plugins.gradle.org/m2/info/solidsoft/pitest/info.solidsoft.pitest.gradle.plugin/maven-metadata.xml)). The Maven Central coordinate stops at 1.15.0 ([Central metadata](https://repo1.maven.org/maven2/info/solidsoft/gradle/pitest/gradle-pitest-plugin/maven-metadata.xml)), so use the portal.
- **1.19.0:**
  - Minimum Gradle 8.4, "initial Gradle 9 support", tested against 8.14 and 9.0.
  - PIT 1.22.1 by default, so set `pitestVersion` explicitly.
  - Java 17 is the minimum.
  - Uses a classpath file by default, which avoids long-classpath problems on Windows (since 1.19.0-rc.3).
  - `pitestReportAggregate` is configuration-cache compatible (since rc.2).
  - Sources: [releases](https://github.com/szpak/gradle-pitest-plugin/releases), [CHANGELOG](https://github.com/szpak/gradle-pitest-plugin/blob/master/CHANGELOG.md).
- **Unreleased 1.20.0:**
  - Fixes Gradle 9 deprecation warnings ([PR #398](https://github.com/szpak/gradle-pitest-plugin/pull/398)). With 1.19.0, `Configuration.setVisible(false)` triggers a deprecation notice on Gradle 9.8.2 ([issue #406](https://github.com/szpak/gradle-pitest-plugin/issues/406), open).
  - Fixes the launcher-version auto-detection for dependency-management-style BOMs ([PR #404](https://github.com/szpak/gradle-pitest-plugin/pull/404), [CHANGELOG](https://github.com/szpak/gradle-pitest-plugin/blob/master/CHANGELOG.md)).
- **Kotlin DSL:** documented throughout the README, including property assignment from Gradle 8.1 ([README](https://github.com/szpak/gradle-pitest-plugin/blob/master/README.md)). Extension properties include `targetClasses`, `excludedClasses`, `threads`, `outputFormats`, `timestampedReports`, `historyInputLocation`, `mutationThreshold`, `testStrengthThreshold`, `coverageThreshold`, `mutationEngine`, `features`, `jvmArgs`, `jvmPath`, `mainProcessJvmArgs` and `addJUnitPlatformLauncher` ([PitestPluginExtension.groovy](https://github.com/szpak/gradle-pitest-plugin/blob/master/src/main/groovy/info/solidsoft/gradle/pitest/PitestPluginExtension.groovy)).
- **Toolchains:** issue [#301](https://github.com/szpak/gradle-pitest-plugin/issues/301) (open since 2021) says PIT runs on the JVM that started Gradle, "not the one selected with the toolchain options". Use `jvmPath` to point PIT at the JDK 25 toolchain.
- **System properties:** the README says PIT runs tests in its own JVM and "if your tests require some system properties, you have to pass them to PIT", through `jvmArgs` ([README](https://github.com/szpak/gradle-pitest-plugin/blob/master/README.md)).

### 3.4 Arcmutate

- **What it is:** a commercial set of PIT plugins "built by the creators of PiTest", Henry Coles and Mark Trudinger; "a product of CloudDev since January 2024" ([arcmutate.com](https://www.arcmutate.com/)).
- **Pricing**, per the same page:
  - **Base $8 per user/month**: extended operators, subsumption, test statistics.
  - **Pro $12 per user/month**: adds Spring, git integration, incremental analysis, priority support.
  - **"Open Source — Free licenses for open-source projects."** The eligibility criteria and how to apply are **unverified**. The pricing and licence pages I tried returned 404; the EULA is at [docs.arcmutate.com/licence.html](https://docs.arcmutate.com/licence.html).
- **Licence file:** you need `arcmutate-licence.txt` in the repository root or the pitest report directory. It can also be downloaded from a subscription URL ([licence management](https://docs.arcmutate.com/docs/licence-management.html)).
- **Kotlin plugin** ([docs](https://docs.arcmutate.com/docs/kotlin.html), [release notes](https://docs.arcmutate.com/docs/releases/kotlin-plugin.html)):
  - Requires pitest 1.31.0 or later and goes on the pitest tool classpath.
  - Filters mutants for coroutines, destructuring, intrinsics, safe casts, generated accessors, `lateinit`, unmatched `when` clauses on enums and sealed classes, var accessors, inlined code and non-null types.
  - Inline-function mutants are merged back onto the original function.
  - `+KOTLIN_NO_NULLS` removes all null-check mutations; `+KOTLIN_EXTRA` filters more aggressively.
  - Adds the mutators `KOTLIN_RETURNS`, `KOTLIN_REMOVE_DISTINCT` and `KOTLIN_REMOVE_SORTED`.
  - 1.2.6 fixed boolean logic in suspend-function code.
  - Latest on Central: **1.5.2**, updated 2026-10-26 ([metadata](https://repo1.maven.org/maven2/com/arcmutate/pitest-kotlin-plugin/maven-metadata.xml)).
  - The docs state **no supported Kotlin version range** (unverified), and say nothing about data classes or Compose.
- **Git plugin** ([docs](https://docs.arcmutate.com/docs/git-integration.html)):
  - `+git` analyses code changed between refs and is meant for pull requests and local feedback.
  - `+git_test` analyses code executed by changed tests.
  - `+git_mixed` combines both.
  - Pull-request integrations exist for GitHub, GitLab, Bitbucket and Azure DevOps ([docs index](https://docs.arcmutate.com/)). **OneDev isn't listed.** **Inference:** the local `+git` analysis should work on any git checkout, but nothing will post results to OneDev pull requests.
- **Other features:**
  - Better history files (`+arcmutate_history`): human-readable and stable; they rely on class-file hashes, so bytecode must match across machines ([history](https://docs.arcmutate.com/docs/history.html)).
  - Extreme mutation ([extreme](https://docs.arcmutate.com/docs/extreme.html)).
  - An accelerator plugin for some JUnit 5 codebases and `+auto_threads` ([performance](https://docs.arcmutate.com/docs/performance.html)).
- **Claim on the home page:** "Research at Google found that mutation testing could have caught nearly 3 out of 4 high-priority production bugs". **Unverified**: I didn't locate that figure in the Google papers' abstracts (§5).

### 3.5 dan323/pitest-kotlin-plugin (free)

Source: [README](https://github.com/dan323/pitest-kotlin-plugin). Released on Maven Central as `io.github.dan323:pitest-kotlin-plugin:0.4.0` on 2026-11-20 ([metadata](https://repo1.maven.org/maven2/io/github/dan323/pitest-kotlin-plugin/maven-metadata.xml)). The repository was created 2026-11-14 and has 3 stars.

- **Requirements:** PIT 1.30.2+ on a Java 17+ runtime.
- **Filters**, on by default:
  - `FKTINLINE`: inlined stdlib code.
  - `FKTINTRINSICS`: compiler null checks, the `lateinit` guard, `InlineMarker`.
  - `FKTCORO`: coroutine state-machine plumbing.
  - `FKTUNIT`, `FKTFORINLINE`, `FKTNONNULL`, `FKTELVISDEDUP`.
  - `FKTWHEN`: the exhaustive-`when` `NoWhenBranchMatchedException`.
  - `FKTMESSAGE` is opt-in.
- **Mutators**, opt-in: elvis always/never default, safe-call never-null, stdlib swaps, remove `distinct` and `sorted`.
- **Kotlin versions:** CI tests Kotlin 2.1.20, 2.2.20, 2.3.20 and **2.4.21**.
- **Its own measurements:** kotlin-result went from 1384 to 478 mutants. About 1 % of mutants flipped between identical runs because of test flakiness.
- **Its own limitation:** "PIT cannot see logic inside `inline` functions"; on inline-heavy code most mutants stay `NO_COVERAGE`.
- **Caveat:** single author, 6 weeks old.

### 3.6 Descartes (extreme mutation)

- **What it does:** a PIT mutation engine implementing the extreme operators from Niedermayr et al. ([README](https://github.com/STAMP-project/pitest-descartes)). The operators are `void` (empty body), `null`, `empty` (arrays), constants (`true`, `false`, `0`, `1`, `""`, …) and `new` ([operators](https://stamp-project.github.io/pitest-descartes/mutation-operators.html)).
- **Reports:** the METHOD report classifies each method as tested, partially-tested, pseudo-tested or not-covered ([output formats](https://stamp-project.github.io/pitest-descartes/output-formats.html)).
- **Versions:** latest **1.3.4**, released 2025-09-19 ([releases](https://github.com/STAMP-project/pitest-descartes/releases), [Central](https://repo1.maven.org/maven2/eu/stamp-project/descartes/maven-metadata.xml)). The docs' example uses pitest 1.20.2 ([running](https://stamp-project.github.io/pitest-descartes/running-on-your-project.html)). Compatibility with PIT 1.31.x is **unverified**. (The GitHub README shows the version "1.3.34", which isn't on Central; the docs site says 1.3.4.)
- **Licence:** LGPL-3.0.
- **Kotlin:** not mentioned anywhere in its docs.

### 3.7 Kotlin compiler-plugin (K2 IR) and source-level tools

These tools avoid bytecode junk by construction, because they mutate before compiler lowering. All of them couple tightly to Kotlin compiler internals. For reference, Kotlin 2.5.0 was released on 2026-12-02 ([JetBrains/kotlin releases](https://github.com/JetBrains/kotlin/releases)). This project is on 2.4.21.

- **mutakt** ([README](https://github.com/Na2te/mutakt)):
  - "Use mutakt 0.2.1 with Kotlin 2.4.21"; Gradle 8.3+, Gradle on JDK 17+.
  - The README's example uses `junit-bom:6.1.3`.
  - Supports "JUnit 5/6, Kotest, JUnit 4 and TestNG".
  - Run with `./gradlew mutate -Pmutakt=true`.
  - On Maven Central as v0.2.1, released 2026-12-03.
  - 0 stars, one author. The README doesn't document diff mode or the Compose behavior.
- **mutflow** ([README](https://github.com/anschnapp/mutflow)):
  - Mutants are compiled in once and activated only inside `MutFlow.underTest { }` blocks in tests.
  - Production JARs stay clean (dual compilation).
  - Version table: 1.8.0+ needs Kotlin 2.5.x; **1.0.2–1.7.1 need 2.4.x**.
  - **Inference:** it needs every test edited to wrap the action, so it doesn't fit grading 972 existing tests as they are.
- **krispr** ([README](https://github.com/timusus/krispr)):
  - K2 IR before lowering, so "it never sees … null-check intrinsics, data class members, coroutine state machines, default-argument bridges".
  - Kotlin 2.1.20–2.4.x; JUnit 4 or JUnit Platform.
  - Has a diff mode.
  - "A prototype, version 0.1"; composite build only.
  - Its comparison with PIT (61 % vs 14 % of survivors judged real test gaps) was rated by "Claude subagents, not developers", per its own caveat. Treat it as indicative only.
- **komust** ([README](https://github.com/MihaFriskovec/komust)):
  - Git-diff scope by default.
  - "Alpha evaluation prerelease", unpublished 0.1.0-SNAPSHOT.
  - Exact pin to Kotlin 2.4.0.
  - GitHub detects no standard licence.
- **kaputt** ([README](https://github.com/JohannesPtaszyk/kaputt)):
  - Kotlin IR, aimed at multiplatform.
  - Excludes generated code, including "Compose resource accessors".
  - Writes PIT-format XML and SARIF.
  - Unpublished; "Windows is untested".
- **Mutant Kraken** ([README](https://github.com/JosueMolinaMorales/mutant-kraken)):
  - A Rust CLI that rewrites Kotlin source and runs `gradlew test` per mutant in copies of the project.
  - "Currently in beta and is not ready for production use".
  - v0.2.0 on 2026-12-21; MIT.
- **Names from the brief that I couldn't find** as Kotlin mutation tools on GitHub: "Mutekt", "Kmutate", "kotlin-mutation-testing" (no such repository found; kaputt's quick start refers to a local checkout directory of that name). They're **unverified**, possibly nonexistent.

### 3.8 Other JVM tools (not suitable here)

- **Major:** a mutator "plugin for the javac Java compiler" plus an analyzer. The getting-started page asks you to verify "a Java-8 compiler" ([mutation-testing.org](https://mutation-testing.org/)). It can't mutate Kotlin, because it hooks javac.
- **LittleDarwin:** a "Java Mutation Testing Framework Written in Python". It mutates Java source, and the documented flow is Maven ([repo](https://github.com/aliparsai/LittleDarwin)). Last push 2026-05-31; GPL-3.0. Not Kotlin.
- **Javalanche:** last push 2022-06-20 ([repo](https://github.com/david-schuler/javalanche)). **muJava:** last push 2019-03-28 ([repo](https://github.com/jeffoffutt/muJava)). **Jumble:** a JUnit-era, class-level tool ([site](https://jumble.sourceforge.net/)). All are unmaintained or Java-only.
- **Stryker:** supports JavaScript/TypeScript, C# and Scala only ([stryker-mutator.io](https://stryker-mutator.io/)). Stryker4s is "Mutation testing for Scala" ([repo](https://github.com/stryker-mutator/stryker4s)). There's no JVM or Kotlin flavor.

### 3.9 IDE integrations (JetBrains Marketplace)

JetBrains itself offers no mutation testing tool. I found none on the Marketplace from the JetBrains vendor (search API, 2026-12-25). Third-party plugins:

- **PIT Mutation Testing** ([plugin 7119](https://plugins.jetbrains.com/plugin/7119-pit-mutation-testing), source [mjedynak/pit-idea-plugin](https://github.com/mjedynak/pit-idea-plugin), MIT): "Bundled with PIT 1.30.0 and JUnit5 plugin 1.2.3"; latest 1.4.14 on 2026-09-05; ~100k downloads.
- **PITest** ([plugin 27437](https://plugins.jetbrains.com/plugin/27437-pitest), [bmccar/pitest-idea](https://github.com/bmccar/pitest-idea)): 0.7.0 on 2025-09-13.
- Older or narrower: Pitest-Gradle/TestCraft (until build 243), PITmutationmate (until 241).

## 4. Compatibility risks for this project

1. **JUnit 6.1.3:** there's no official JUnit 6 statement from pitest-junit5-plugin, and [#113](https://github.com/pitest/pitest-junit5-plugin/issues/113) is open. The evidence is mixed: one failure report (Spring Boot 4, JUnit 6.0.3) and one success report on exactly JUnit 6.1.3 with PIT 1.30.1, junit5-plugin 1.2.3 and gradle plugin 1.19.0. The project already declares `junit-platform-launcher` explicitly through the BOM (`testRuntimeOnly(libs.junit.launcher)`). If PIT reports 0 % coverage, try `addJUnitPlatformLauncher = false` per the maintainer's suggestion. **Verify with a spike;** this is the biggest risk.
2. **JDK 25 toolchain vs. the Gradle JVM:** the Gradle plugin starts PIT with the JVM running Gradle, not the toolchain ([#301](https://github.com/szpak/gradle-pitest-plugin/issues/301)). PIT ≥1.31 needs Java 17 or later at run time. **Inference:** the main classes are compiled for JDK 25, so the PIT child JVMs must also be 25+. Set `jvmPath` from `javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }`.
3. **Gradle 9.8.2:** 1.19.0 was tested on Gradle 8.14 and 9.0 only, and prints a deprecation warning on 9.8.2 ([#406](https://github.com/szpak/gradle-pitest-plugin/issues/406)). The fix sits in an unreleased 1.20.0.
4. **Kotlin 2.4.21 bytecode noise:** core PIT filters only line-0 mutants. Arcmutate (no Kotlin version range stated) or dan323 (CI-tested on 2.4.21) are needed for intrinsics, inline functions and coroutines. Arcmutate requires PIT ≥1.31.0; dan323 requires ≥1.30.2.
5. **Compose compiler output:** none of the bytecode tools documents filtering code generated by the Compose compiler plugin. Arcmutate's Kotlin page doesn't mention Compose; dan323's README doesn't either. **Inference:** expect many unkillable or irrelevant mutants in `@Composable` functions (47 source files). Start with `excludedClasses` for UI packages. Alternatively, an annotation named `DoNotMutate` or `Generated`, which PIT skips since 1.2.1, could mark UI-only code, but that needs agreement because it touches production code.
6. **Timing-sensitive tests:** about 20 test files use wall-clock budgets (`PerfBudget`, `measureTime`, `System.nanoTime`). The `UiBridgeTest` 50 ms test is already flaky on a busy machine (`AGENTS.md`). PIT runs tests repeatedly in parallel child JVMs, so pass `-DperfBudgetFactor=…` through `jvmArgs` (the README says PIT doesn't inherit `test` task system properties), or exclude these tests.
7. **Integration tests:** they are tagged `integration` and need Docker. Exclude them through `excludedGroups` (pitest-junit5-plugin supports tag filtering via PIT's groups; **unverified** for JUnit 6). They'd also make each mutant very slow.
8. **OneDev CI:** Arcmutate's pull-request decoration doesn't support OneDev. You'd get HTML/XML artifacts only. PIT history files are a possible incremental cache, with the caveats on the PIT site.
9. **Licensee plugin and the decision log:** adding `info.solidsoft.pitest` and PIT plugins changes the build. Record the choice (D-number) per `AGENTS.md`. Whether `app.cash.licensee` inspects the `pitest` configuration is **unverified**.

## 5. Methodology (primary sources)

- **Mutation score:** the percentage of mutants a test suite distinguishes from the original program (Just et al., §1, below). PIT's `mutationThreshold` is killed / all mutants, and "test strength" is killed / (killed + survived), excluding no-coverage mutants ([PIT command line](https://pitest.org/quickstart/commandline/)). For AI-generated tests that execute code without asserting much, test strength separates "not executed" from "executed but not checked".
- **Mutants as a stand-in for real faults:** Just, Jalali, Inozemtseva, Ernst, Holmes, Fraser, *Are mutants a valid substitute for real faults in software testing?*, FSE 2014, [doi:10.1145/2635868.2635929](https://doi.org/10.1145/2635868.2635929) ([PDF](https://homes.cs.washington.edu/~rjust/publ/mutants_real_faults_fse_2014.pdf)). The study used 357 real faults in 5 programs. The abstract reports "a statistically significant correlation between mutant detection and real fault detection, independently of code coverage". The contributions list a coupling effect for 73 % of real faults; 10 % need stronger operators and 17 % aren't coupled to mutants.
- **Equivalent mutants:** some mutants can't change behavior, such as `i >= 1` vs. `i > 1` when `i` is always 2. PIT avoids some classes of them, for example logging calls ([PIT basic concepts](https://pitest.org/quickstart/basic_concepts/)). Survey: Madeyski, Orzeszyna, Torkar, Józala, *Overcoming the Equivalent Mutant Problem*, IEEE TSE 40(1), 2014, [doi:10.1109/TSE.2013.44](https://doi.org/10.1109/TSE.2013.44). In practice, don't chase 100 %. Triage survivors instead.
- **Google, diff-based mutation testing:**
  - Petrović & Ivanković, *State of Mutation Testing at Google*, ICSE-SEIP 2018, [doi:10.1145/3183519.3183521](https://doi.org/10.1145/3183519.3183521). A "diff-based probabilistic approach" that omits uncovered lines and "arid" lines and surfaces results in code review, used by 6,000 engineers (abstract via Semantic Scholar).
  - Petrović, Ivanković, Fraser, Just, *Practical Mutation Testing at Scale: A view from Google*, IEEE TSE 2022, [doi:10.1109/TSE.2021.3107634](https://doi.org/10.1109/TSE.2021.3107634), [arXiv:2102.11378](https://arxiv.org/abs/2102.11378). Mutates only changed code during review, filters irrelevant mutants, limits mutants per line and per review, and selects operators by historical performance.
  - Petrović, Ivanković, Fraser, Just, *Does Mutation Testing Improve Testing Practices?*, ICSE 2021, [doi:10.1109/ICSE43902.2021.00087](https://doi.org/10.1109/ICSE43902.2021.00087), [arXiv:2103.07189](https://arxiv.org/abs/2103.07189). About 15 million mutants. Developers exposed to mutants write more and better tests, and mutants are coupled with real high-priority faults.
- **Extreme mutation and pseudo-tested methods:**
  - Niedermayr, Juergens, Wagner, *Will my tests tell me if I break this code?*, CSED 2016, [doi:10.1145/2896941.2896944](https://doi.org/10.1145/2896941.2896944). Introduces pseudo-tested methods: covered, but no test fails when the body is removed.
  - Vera-Pérez, Danglot, Monperrus, Baudry, *A comprehensive study of pseudo-tested methods*, EMSE 2019, [doi:10.1007/s10664-018-9653-2](https://doi.org/10.1007/s10664-018-9653-2). A replication on 28K+ methods; pseudo-tested methods exist in all subjects.
  - Vera-Pérez, Monperrus, Baudry, *Descartes: a PITest engine to detect pseudo-tested methods*, ASE 2018 tool demo, [doi:10.1145/3238147.3240474](https://doi.org/10.1145/3238147.3240474).
  - Arcmutate makes the same argument for extreme mode as an easy whole-codebase entry point ([extreme](https://docs.arcmutate.com/docs/extreme.html)).
- **Applied to ~1k AI-generated tests** (inference, following the sources above):
  1. Run extreme mutation first, for a pseudo-tested-method map.
  2. Run fine-grained mutation on the core logic and track test strength rather than raw score.
  3. Then switch to diff-based runs on new changes, Google style, so the cost stays per change rather than per codebase.

## 6. Open questions and unverified items

- Whether PIT 1.31.1 + junit5-plugin 1.2.3 runs this project's JUnit 6.1.3 suite correctly, including the Compose `runComposeUiTest`/`ImageComposeScene` tests. Only one external success report exists, for PIT 1.30.1. **Needs a local spike.**
- Arcmutate open-source licence: eligibility criteria and application process (the home page only says "Free licenses for open-source projects"). The Kotlin plugin's supported Kotlin version range. Whether it filters Compose-generated code or data-class members, which its docs don't mention.
- Descartes 1.3.4 compatibility with PIT 1.31.x (its docs show 1.20.2).
- Whether `excludedGroups` tag filtering works with JUnit 6 in pitest-junit5-plugin 1.2.3.
- The source of Arcmutate's "nearly 3 out of 4 high-priority production bugs" claim; I didn't trace it to a specific paper sentence.
- When gradle-pitest-plugin 1.20.0 will be released, which fixes the Gradle 9 deprecation warnings ([#406](https://github.com/szpak/gradle-pitest-plugin/issues/406)).
- Whether "Mutekt", "Kmutate" or "kotlin-mutation-testing" exist as separate tools; none found.
- mutakt and the other IR tools: real-world behavior on Compose code and on Windows. kaputt says Windows is untested; the others don't say.
- Run-time cost on this codebase. Not measured. AGENTS.md requires a measurement before any performance claim.
