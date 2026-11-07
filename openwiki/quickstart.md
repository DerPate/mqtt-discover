---
type: guide
title: Quickstart
description: Orientation for a new maintainer of the Kotlin/Compose Desktop MQTT Explorer — what it does, the toolchain, how to build, run, test, load-test and package it, and which wiki page to read for each kind of task.
tags: [quickstart, build, onboarding, gradle]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-81d5f1627e19148569f46f81
    resource: repo://gradle/libs.versions.toml
  - id: openwiki-source-fff836af5bcd52e8a5a5a30b
    resource: repo://src/main/kotlin/app/mqttexplorer/AppGraph.kt
  - id: openwiki-source-c1dcf81f0ae2e9c249dea0bf
    resource: repo://src/main/kotlin/app/mqttexplorer/Main.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T09:08:33.213Z
---

# Quickstart

MQTT Explorer is a Kotlin/Compose Desktop tool for inspecting and publishing to internal HiveMQ brokers over mTLS: one active environment at a time, a virtualized topic tree with aggregate counts, bounded session-only history, inspection of JSON/text payloads up to 25 MB, and a publisher with MQTT 5 properties and retained-message clearing. Linux and Windows are the target platforms.

The design lives in `mqtt-explorer-design-spec.md`; delivery is planned in `docs/superpowers/plans/` (the master plan holds the status board and the decision log); evidence is in `docs/evidence/`.

## Toolchain

One Gradle project (`build.gradle.kts`, versions in `gradle/libs.versions.toml`): Kotlin 2.4 on JDK 25 (toolchain), Compose Multiplatform 1.12 with Material 3, kotlinx-coroutines, HiveMQ MQTT client 1.4.1, BouncyCastle (PEM), Jackson, OSHI (process memory), JBoss Logging + LogManager; JUnit 6, Compose UI test and Testcontainers (HiveMQ CE) for tests. No DI framework: `AppGraph` wires everything.

## Common commands

| Task | Command |
| --- | --- |
| Run the app | `./gradlew run` |
| Unit and UI tests | `./gradlew test` |
| Integration tests (Docker) | `./gradlew integrationTest` |
| Load scenarios | `./gradlew loadNormal -Pduration=PT2M`, `loadBurst`, `loadLarge`, `loadCardinality` |
| App image with bundled runtime | `./gradlew createDistributable` |

Useful system properties: `-Dmqttexplorer.report=<file>` writes a JSON diagnostics report; `-Dmqttexplorer.autoconnect` connects the last active profile on start.

Where the app keeps things: profiles in `~/.config/mqtt-explorer/profiles.json` (Windows `%APPDATA%\mqtt-explorer\`), logs in `~/.local/state/mqtt-explorer/` (Windows `%LOCALAPPDATA%\mqtt-explorer\logs\`). No messages, passwords or keys are ever stored.

## Where to look

| If you need to… | Read |
| --- | --- |
| Understand the overall structure and threading | [Architecture overview](architecture/overview.md) |
| Change connect, reconnect, mTLS or subscriptions | [Connection lifecycle and mTLS](connection/lifecycle-and-mtls.md) |
| Change the profile document, locations, secrets or limits | [Profiles and configuration](configuration/profiles.md) |
| Touch the receive path, flush cadence or overload behavior | [Ingress, state owner and UI bridge](runtime/ingress-state-owner-ui-bridge.md) |
| Change the tree, counters, previews or topology limit | [Topic index and tree](runtime/topic-index-and-tree.md) |
| Change history, memory budgets or eviction | [History, payload ledger and memory governor](runtime/history-ledger-memory-governor.md) |
| Change the payload viewer, formatter or search | [Payload viewer, formatting and search](payload/viewer-formatting-search.md) |
| Change publishing, properties or outcome texts | [Publisher and outcomes](publisher/publishing-and-outcomes.md) |
| Add diagnostics or log events | [Diagnostics and logging](operations/diagnostics-and-logging.md) |
| Run performance evidence or release gates | [Load harness and release gates](operations/load-harness-and-release-gates.md) |
| Build or check a release package | [Packaging](operations/packaging.md) |
| Build, package or check on Windows | [Windows](operations/windows.md) |
| Write or find tests | [Testing](testing/test-strategy.md) |

## Ground rules from the plan

- Runtime state is mutated only on the state-owner thread; the MQTT callback only enqueues.
- Every asynchronous result carries a generation or revision; stale results are dropped, never applied.
- Logs and diagnostics never contain payloads, passwords, keys or property values.
- Visible UI changes not in `mockup/layout-mockup.html` or spec §14 are agreed with the user first.
