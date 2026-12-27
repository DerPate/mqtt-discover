<!-- OPENWIKI:START -->

## OpenWiki

This repository has a generated `openwiki/` evidence index. It is optional just-in-time context, not required startup reading.

- Do not enumerate, preload, or search wikis at task start. Use retrieval when the user asks for it, when unfamiliar architecture or dependency behavior materially affects the task, or when source inspection leaves an important uncertainty. Stop once the question is grounded.
- When those conditions apply and OpenWiki retrieval tools are available, use `openwiki_search` for just-in-time context and `openwiki_read` for the relevant complete sections. If search returns `workspace_required`, ask which listed workspace to use and retry with its ID.
- Use `openwiki_list_workspaces` or `openwiki_list_wikis` when workspace membership itself needs to be discovered.
- If the retrieval tools are unavailable, read `openwiki/quickstart.md` and follow its links to the relevant pages.
- Treat source code and tests as authoritative. A brief's unknowns and review items are verification gaps, not automatic requirements.
- Prefer the narrowest quiet validation that proves the changed behavior. Preserve complete failure output.

Use the repository's documented maintenance process to refresh generated pages after source changes. Check its configuration and completed runs before relying on automatic updates. Do not hand-edit generated OpenWiki pages unless explicitly asked; prefer updating source code/docs and letting OpenWiki regenerate.

<!-- OPENWIKI:END -->

## Working in this repository

MQTT Discover (`mqtt-discover`, package `app.mqttdiscover`) is a Kotlin/Compose Desktop client for HiveMQ brokers (plain, TLS or mTLS, over TCP or WebSocket), targeting Linux and Windows. The spec is `mqtt-discover-design-spec.md`; the master plan `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` holds the status board, the decision log (D1–D23) and the backlog. Code conventions, formatting and static analysis are in `CODING_STANDARDS.md`. Build and packaging are described in `BUILDING.md`, releasing in `docs/release/README.md`.

### Process

- Read the master plan's decision log before changing behavior. A decision marked "Proposed" or an "Open" item is the user's to settle: ask, don't decide silently. Record new decisions there in the same commit.
- If a task runs into a spec contradiction or a library limitation, stop and ask (master plan §2); don't work around it.
- Visible UI changes not covered by `mockup/layout-mockup.html` or spec §14 need the user's agreement first (mockup, then spec, then code). That includes showing new text, such as the app version.
- Test-first for code: write the test, watch it fail for the expected reason, then implement. If a reported bug doesn't reproduce, say so; don't add a speculative fix.
- One branch per piece of work and one commit per task, with conventional prefixes (`feat`, `fix`, `perf`, `refactor`, `test`, `build`, `docs`). Don't push or merge unless asked.
- The `openwiki/` wiki is updated locally with the OpenWiki tools (the `openwiki` skill and its MCP server, `openwiki_begin` … `openwiki_finish`), never by a scheduled GitHub workflow: GitHub is only a read-only mirror, and no such workflow exists. This rule sits outside the OpenWiki block on purpose, because OpenWiki rewrites that block.

### Verification

- `./gradlew check` runs `spotlessCheck` (ktlint), `detekt` and the unit tests; it must pass before a commit. Fix formatting with `./gradlew spotlessApply`. Don't add detekt findings or grow the baseline to hide them (`CODING_STANDARDS.md`).
- `./gradlew test` covers unit and Compose UI tests (no Docker). `./gradlew integrationTest` needs Docker (HiveMQ CE through Testcontainers). Run the full `test` suite before calling a change done, and the integration suite when broker, connection, logging or ingress code changed.
- Mutation testing runs only locally (D54): when code in a package changes, run `./gradlew pitest -PpitestPackages=<those packages>` and look at the survivors in the changed code (`BUILDING.md`). Nothing runs PIT on CI; don't add it back, the OneDev server can't carry it.
- With `-q`, Gradle prints little; count results from `build/test-results/test/*.xml` and quote failures in full.
- `UiBridgeTest` "20_000 new top-level topics … under 50 ms" is timing-sensitive and can fail on a busy machine. Rerun it before treating it as a regression, and report it if it fails.
- Performance and memory claims need a measurement: load runs (`./gradlew loadBurst`, `loadNormal`, …; add `-PappDir` for the packaged app) or `./gradlew viewerProbe`. Record numbers with run directories in `docs/evidence/`.
- Evidence files that record past runs (`memory.md`, `release-gates.md`, `slice-*.md`, `packaging.md`) are history: add new sections, don't rewrite old numbers or names. Some of them still say `mqtt-explorer`, the name used before D18.

### Architecture rules

- An MQTT callback only calls `IngressQueue.offer`. All topic index, history and ledger state changes happen on the single state-owner thread; UI snapshots are taken there too.
- Every message and publish is bound to a `Generation`. Results from an older generation (environment switch, reconnect) are dropped, never applied.
- `Payload` is immutable and never exposes its array.
- Coroutines and virtual threads are allowed here (D1). The global "no Mutiny, imperative only" rule is about Quarkus services and doesn't apply.
- Wiring is manual in `AppGraph` (no DI framework). Inject through constructors.

### Logging and secrets

- Use JBoss Logging (`org.jboss.logging.Logger`) only. `Logging.configureProviders()` pins jboss-logging to JBoss LogManager, and `slf4j-jboss-logmanager` routes library slf4j output into the same file; keep both.
- Never log payloads, passwords, key material or MQTT property values; topics, sizes, QoS and outcomes are fine. Log `error.message`, not data-class `toString()`. `LoggingTest` guards this.

### Configuration, version and packaging

- JVM options live only in `appJvmArgs` in `build.gradle.kts` (D15: ZGC, `SoftMaxHeapSize=1g`, native heap trim, …). `run`, the distributables, the Arch launcher and the load runner all read it.
- The version lives only in `gradle.properties`, Semantic Versioning (D17); installers get only the numeric core, and the build enforces the MSI limits. The app reads `BuildInfo` (version, commit, HiveMQ client version).
- When a new dependency needs another JDK module, run `./gradlew suggestRuntimeModules` and update `nativeDistributions.modules(...)`. A missing module only fails at run time.
- Compose can't cross-build. Release builds for Windows run on the GitHub mirror (`.github/workflows/release-windows.yml`, D31); other Windows checks need the user's Windows machine. Say so instead of guessing results.
- OneDev is the primary repository and CI; GitHub (`DerPate/mqtt-discover`) is a read-only mirror fed by OneDev jobs. Don't push to GitHub directly.
- `./package-arch.sh` packages the committed HEAD, not the working tree. `./gradlew appImage` needs `mksquashfs`; its runtime download is pinned by SHA-256, so update the URL and hash together.

### UI and memory

- Payload rows and their gutter are painted by `PaintedRowText` (Skia paragraph, closed right after drawing). Don't switch them back to Compose `Text`: per-row text layouts are freed only on GC and pushed RSS past 7 GB while scrolling a 25 MB payload (memory.md, iteration 4). `RowPainterTest` checks that the painted rows still look like Compose text.
- Large payloads (above 1 MB) are view-only (D4); the viewer is virtualized, so decode and highlight only visible rows.

### Safety on the user's machine

- Never use desktop automation or OS input injection (`java.awt.Robot`, xdotool): it triggers Wayland remote-desktop prompts. GUI checks are the user's. Headless rendering through `ImageComposeScene` is fine.
- Don't read or write the user's real configuration or logs (`~/.config/mqtt-discover`, `~/.local/state/mqtt-discover`, the old `mqtt-explorer` directories). Tests and probes use temporary directories; load runs point `XDG_CONFIG_HOME`/`XDG_STATE_HOME` (Windows `APPDATA`/`LOCALAPPDATA`) into their run directory.
- Load runs open the app window. Leave it alone unless the scenario asks for interaction.
