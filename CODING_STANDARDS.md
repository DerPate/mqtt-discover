# Coding standards

How code in MQTT Discover is written. `AGENTS.md` holds the working process (branches, decisions, verification); the spec (`mqtt-discover-design-spec.md`) and the decision log in the master plan say *what* to build. Where a rule here and a decision (D1–Dn) disagree, the decision wins; fix this file in the same commit.

## Tooling

| Tool | What it checks | Run |
|---|---|---|
| Spotless + ktlint 1.8 | Formatting: IntelliJ IDEA style, 4 spaces, 140 columns, trailing commas allowed. Rules live in `.editorconfig`, so IntelliJ formats the same way. | `./gradlew spotlessApply` fixes, `spotlessCheck` checks |
| detekt 2.0 | Static analysis: complexity, naming, exception handling, magic numbers, … Default rules plus `config/detekt/detekt.yml`. detekt knows nothing about Compose, so the config exempts `@Composable` functions from `FunctionNaming` (PascalCase) and `LongMethod`, and turns `MatchingDeclarationName` off (a UI file is named after its composable, while the rule only counts classes). | `./gradlew detekt` |
| `./gradlew check` | Runs both, plus the unit and UI tests. Run it before every commit. | |

- Format before committing; a commit that fails `spotlessCheck` is not done.
- `config/detekt/detekt-baseline.xml` holds the findings that existed when detekt was introduced (2026-11-05). **New code must not add findings.** When you change code that has a baselined finding, fix it and regenerate the baseline (`./gradlew detektBaseline`) in the same commit. Never regenerate the baseline to hide a new finding.
- To silence one finding, use `@Suppress("RuleName")` on the smallest element with a comment saying why. A rule that is wrong for the whole codebase is changed in `detekt.yml` with a reason, not suppressed file by file.
- Formatting-only commits go into `.git-blame-ignore-revs` (`git config blame.ignoreRevsFile .git-blame-ignore-revs`).
- detekt 2.0 is an alpha (1.23 cannot read JVM 25 targets). If it breaks on a Kotlin update, pin the previous Kotlin for the check or report it; don't disable the check silently.

## Kotlin

- **Naming**: types and composables `PascalCase`; functions and properties `camelCase`; `const val` and top-level/object constants `SCREAMING_SNAKE_CASE`; packages by feature (`profiles`, `mqtt`, `runtime`, `payload`, `publisher`, `ui.<area>`), not by layer. A file is named after its main declaration.
- **Immutability first**: `val`, data classes and read-only collections across boundaries. Mutable state lives in exactly one owner (see Architecture). `Payload` is immutable and never exposes its array.
- **Expected failures are values**: model outcomes the caller must handle as sealed types (`ProfileLoadResult`, `ConnectError`, `SendResult`, `TlsError`). Exceptions are for I/O at the edges and for bugs. Catch the narrowest type you can; catching `Exception` needs a comment naming what is thrown (for example `Desktop.open`).
- **No speculative code**: no parameters, interfaces or options without a current caller. No extra validation, fallbacks or error handling beyond what the task needs.
- **Visibility**: the narrowest that works: `private`, then `internal`. Public only for what other packages use.
- **Comments say why, not what**: a KDoc on public types and non-obvious functions, with the spec section or decision it implements (`spec §16`, `D19`). No comments that restate the code; no commented-out code.
- **No hardcoded configuration**: limits and tunables live in `RuntimeLimits` or a named constant; paths come from `ConfigLocation`; the version only from `gradle.properties` (via `BuildInfo`); JVM options only from `appJvmArgs` in `build.gradle.kts`.
- **Wiring**: manual, in `AppGraph`. Dependencies go in through the constructor; no service locators, no global mutable singletons. The one exception is `Tokens.theme` (D48). `object` is fine for stateless helpers and read-only build data.
- **Concurrency**: coroutines and virtual threads are allowed (D1). Never block the UI thread: file, TLS and clipboard work of any size runs on `Dispatchers.IO` or the owning worker.

## Architecture rules (enforced in review)

- An MQTT callback only calls `IngressQueue.offer`. Topic index, history and ledger state change only on the single state-owner thread; UI snapshots are taken there too.
- Every message and publish is bound to a `Generation`; results from an older generation are dropped, never applied.
- Large payloads (above 1 MB) are view-only (D4). The viewer is virtualized: decode and highlight only visible rows.
- Payload rows and their gutter are painted by `PaintedRowText`, not Compose `Text` (memory, see `docs/evidence/memory.md`).

## Compose UI

- Composables are stateless where possible: data in, callbacks out (`onConnect`, `onAbout`). State holders (`ProfilesDialogState`, `SelectionState`) are plain classes and are tested on their own.
- Colors, fonts and text sizes come from `Tokens` only. Colors change with the theme (D48): read them where they are used, never into a top-level or `object` `val`, and key a `remember` that holds colored text on `Tokens.theme`. They mirror `mockup/layout-mockup.html`. A visible change needs the mockup first, then the spec (§14), then code.
- Literal dp/sp values (`12.dp`) are fine; detekt's `MagicNumber` ignores extension-function receivers. Other numbers (durations, fractions, limits) get a named constant; values used in more than one place become a `Tokens` entry.
- Every interactive element has a role and an accessible name (`Role.Button`, `contentDescription` for icon-only buttons), so UI tests and screen readers can find it.

## Logging and secrets

- JBoss Logging only (`org.jboss.logging.Logger`, one `private val LOG` per file). Library slf4j output is routed into the same log.
- Never log payloads, passwords, key material or MQTT property values. Topics, sizes, QoS and outcomes are fine. Log `error.message`, not a data class `toString()`. `LoggingTest` guards this.
- Use format methods (`LOG.infof("… %s", x)`), not string concatenation.

## Tests

- Test first: write the test, see it fail for the expected reason, then implement. A bug fix starts with a test that reproduces it.
- JUnit 5 with `kotlin.test` assertions. Test names are sentences in backticks that state the behavior (`` `a failed copy leaves neither a profiles file nor a temporary file` ``).
- Compose UI: `runComposeUiTest`, finding nodes by text, tag or content description; headless rendering through `ImageComposeScene` for visual checks. No `java.awt.Robot` or other input injection.
- Integration tests (`*IT`) use HiveMQ CE through Testcontainers and run with `./gradlew integrationTest`; don't mock the broker in them.
- Every integration test and lifecycle method gets 3 minutes (JUnit default timeout, separate thread) and the whole task 20 minutes, so a broker reply that never comes fails the test instead of hanging the run. A test that legitimately needs longer sets its own `@Timeout`.
- Tests use temporary directories (`@TempDir`) and never touch the user's real configuration or logs.
- Claims about performance or memory need a measurement (load runs or `viewerProbe`), recorded in `docs/evidence/`.

## Commits

- One logical change per commit, conventional prefix (`feat`, `fix`, `perf`, `refactor`, `test`, `build`, `docs`, `style`). Spec, mockup and decision-log updates go in the commit that needs them.
