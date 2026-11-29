---
type: guide
title: Quickstart
description: Orientation for a new maintainer of MQTT Discover, the Kotlin/Compose Desktop client for HiveMQ brokers — what it does, the toolchain, how to build, run, test, load-test and package it, and which wiki page to read for each kind of task.
tags: [quickstart, build, onboarding, gradle]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:57:28.618Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-81d5f1627e19148569f46f81
    resource: repo://gradle/libs.versions.toml
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-d3085583d83127a3cb4e9032
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConfigLocation.kt
generated: { by: "claude-code", at: "2026-11-28T16:57:28.618Z" }
---

# Quickstart

MQTT Discover (`mqtt-discover`, package `app.mqttdiscover`; called MQTT Explorer before decision D18) is a Kotlin/Compose Desktop client for HiveMQ brokers over plain TCP, TLS or mTLS, on TCP or WebSocket: one active environment at a time, a virtualized topic tree with aggregate counts, bounded session-only history, inspection of JSON/text payloads up to 25 MB, a Changes view that diffs a message against its predecessor or a chosen base, JSON Lines export of a topic or subtree, and a publisher with MQTT 5 properties and retained-message clearing. Linux and Windows are the target platforms.

The design lives in `mqtt-discover-design-spec.md`; delivery is planned in `docs/superpowers/plans/` (the master plan `2026-11-03-mqtt-discover-master.md` holds the status board, the decision log and the backlog; slice designs are in `docs/superpowers/specs/`); evidence is in `docs/evidence/`. Working rules for contributors are in `AGENTS.md` and `CODING_STANDARDS.md`.

## Toolchain

One Gradle project (`build.gradle.kts`, versions in `gradle/libs.versions.toml`): Kotlin 2.4 on JDK 25 (toolchain), Compose Multiplatform 1.12 with Material 3, kotlinx-coroutines, HiveMQ MQTT client 1.4.1 (with its WebSocket module), BouncyCastle (PEM), Jackson, java-diff-utils 4.18 (Changes view), OSHI (process memory), JBoss Logging + LogManager; JUnit 6, Compose UI test and Testcontainers (HiveMQ CE) for tests; Spotless (ktlint) and detekt for static checks. No DI framework: `AppGraph` wires everything.

## Common commands

| Task | Command |
| --- | --- |
| Run the app | `./gradlew run` |
| Format, static analysis and unit/UI tests (must pass before a commit) | `./gradlew check` (fix formatting with `./gradlew spotlessApply`) |
| Unit and UI tests | `./gradlew test` |
| Integration tests (Docker) | `./gradlew integrationTest` |
| Load scenarios | `./gradlew loadNormal -Pduration=PT2M`, `loadBurst`, `loadLarge`, `loadCardinality` |
| Off-screen payload scroll memory probe | `./gradlew viewerProbe` |
| App image with bundled runtime | `./gradlew createDistributable` |

Useful system properties: `-Dmqttdiscover.report=<file>` writes a JSON diagnostics report; `-Dmqttdiscover.autoconnect` connects the last active profile on start.

Where the app keeps things: profiles in `~/.config/mqtt-discover/profiles.json` (Windows `%APPDATA%\mqtt-discover\`), logs in `~/.local/state/mqtt-discover/` (Windows `%LOCALAPPDATA%\mqtt-discover\logs\`). On first start, profiles of the former `mqtt-explorer` directory are copied over. No messages, passwords or keys are ever stored; exports are written only where the user saves them.

## Where to look

| If you need to… | Read |
| --- | --- |
| Understand the overall structure and threading | [Architecture overview](architecture/overview.md) |
| Change connect, reconnect, transport, TLS/mTLS or subscriptions | [Connection lifecycle, transport and TLS](connection/lifecycle-and-mtls.md) |
| Change the profile document, locations, secrets or limits | [Profiles and configuration](configuration/profiles.md) |
| Touch the receive path, flush cadence or overload behavior | [Ingress, state owner and UI bridge](runtime/ingress-state-owner-ui-bridge.md) |
| Change the tree, counters, previews or topology limit | [Topic index and tree](runtime/topic-index-and-tree.md) |
| Change tree multi-select, Clear retained… or Copy latest message | [Tree multi-select and actions](runtime/tree-actions.md) |
| Change history, memory budgets, ledger holds or eviction | [History, payload ledger and memory governor](runtime/history-ledger-memory-governor.md) |
| Change the payload viewer, formatter or search | [Payload viewer, formatting and search](payload/viewer-formatting-search.md) |
| Change the Changes view, the base or the diff budgets | [Changes view and message diff](compare/changes-view-and-diff.md) |
| Change the export format, scopes or the export dialog | [JSON Lines export](export/json-lines-export.md) |
| Change publishing, properties or outcome texts | [Publisher and outcomes](publisher/publishing-and-outcomes.md) |
| Add diagnostics or log events | [Diagnostics and logging](operations/diagnostics-and-logging.md) |
| Run performance evidence or release gates | [Load harness and release gates](operations/load-harness-and-release-gates.md) |
| Build or check a release package | [Packaging](operations/packaging.md) |
| Version, tag a release or change CI jobs | [Versioning, release and CI](operations/release-and-ci.md) |
| Change the public website or its downloads | [Website](website/site.md) |
| Build, package or check on Windows | [Windows](operations/windows.md) |
| Write or find tests, formatting and detekt rules | [Testing and code quality](testing/test-strategy.md) |

## Ground rules from the plan

- Runtime state is mutated only on the state-owner thread; the MQTT callback only enqueues.
- Every asynchronous result carries a generation or revision; stale results are dropped, never applied.
- Anything that keeps a payload alive (pin, base, draft, formatted copy, compare, export) holds it in the payload ledger and releases it when done.
- Logs, diagnostics and exports never contain passwords, keys or the client ID; logs and diagnostics also never contain payloads or property values.
- Visible UI changes not in `mockup/layout-mockup.html` or spec §14 are agreed with the user first.
