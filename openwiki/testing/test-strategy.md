---
type: testing
title: Testing
description: How the project is tested — fast unit and Compose UI tests, Testcontainers integration tests against HiveMQ CE with mTLS under the integration tag, the shared fixtures (TestPki, HiveMqTlsBroker, FakeBroker), and which suites guard which invariants.
tags: [testing, junit, testcontainers, compose-ui-test, hivemq]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-709a111a2838e6895fe91bfd
    resource: repo://src/test/kotlin/app/mqttexplorer/AppGraphIT.kt
  - id: openwiki-source-541792efa40faa23bdfa819e
    resource: repo://src/test/kotlin/app/mqttexplorer/IsolationIT.kt
  - id: openwiki-source-5e33513ccd60617f3c8d5478
    resource: repo://src/test/kotlin/app/mqttexplorer/testing/FakeMqttConnection.kt
  - id: openwiki-source-8573f465f930fa65aec57c52
    resource: repo://src/test/kotlin/app/mqttexplorer/testing/HiveMqTlsBroker.kt
generated: { by: "claude-code", at: "2026-11-04T10:37:29.057Z" }
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T10:37:29.057Z
---

# Testing

## Commands

| Command | Runs |
| --- | --- |
| `./gradlew test` | Unit and Compose UI tests; excludes the `integration` tag |
| `./gradlew integrationTest` | Tests tagged `@Tag("integration")` (`*IT` classes) against Docker containers |
| `./gradlew test --tests 'app.mqttexplorer.diag.*'` | One package, as task briefs use |

Integration tests need Docker. Every test task runs with `-Djava.util.logging.manager=org.jboss.logmanager.LogManager`, like the app. Load scenarios are not tests; see [Load harness and release gates](../operations/load-harness-and-release-gates.md).

## Kinds of tests

- **Unit tests** use real components and fakes only at the network boundary. Coroutine code runs under `kotlinx-coroutines-test` with a `StandardTestDispatcher`, so time (flush intervals, backoff) is virtual. Note that `advanceUntilIdle` does not drive coroutines in `backgroundScope`; tests that need long-lived collectors either cancel children at the end or drive them with `runCurrent`.
- **Compose UI tests** (`runComposeUiTest`) render panes with fixed `UiRevision`/`StatusCounters` and assert visible copy, e.g. `StatusStripUiTest`, `TreePaneUiTest`, `InspectPaneUiTest`, `PublishPaneUiTest`, `OverloadUiTest`.
- **Integration tests** run the real HiveMQ client against `hivemq/hivemq-ce:2026.5` with mTLS.

## Fixtures (`src/test/kotlin/app/mqttexplorer/testing`)

- `TestPki`: a throwaway CA that issues server and client certificates and writes them as PEM (PKCS#8, PKCS#1, SEC1, encrypted), PKCS#12 or JKS.
- `HiveMqTlsBroker`: HiveMQ CE with a client-auth-required TLS listener on 8883 and a plain listener on 1883 for helper publishers; options for retain availability, maximum QoS and fixed host ports. `pause`/`unpause` simulate a dead network link; `restart` (fixed ports only) is a graceful Docker restart and `crash` a kill-and-start; both keep the host ports, and neither keeps retained messages, because this broker configuration holds them in memory only.
- `FakeBroker` / `FakeMqttConnection`: an in-memory `MqttConnectionFactory` with scripted connect results, publish gates and loss injection.
- `runtime/Records.kt`: `rec(...)` builds `MessageRecord`s.

## What guards what

| Invariant | Tests |
| --- | --- |
| Exact topic parsing, aggregates, preview from exact topic only | `TopicNamesTest`, `TopicIndexTest`, `PreviewTextTest` |
| Periodic flush, full-snapshot revisions, ordering | `UiBridgeTest`, `StateOwnerTest` |
| Memory accounting and eviction order | `PayloadLedgerTest`, `HistoryStoreTest`, `MemoryGovernorTest`, `UiBridgeMemoryTest` |
| Distinct overload outcomes | `OverloadOutcomesTest`, `OverloadUiTest` |
| Large payloads, formatting, search, cancellation | `RowIndexTest`, `JsonStreamFormatterTest`, `PayloadSearchTest`, `PayloadJobsTest` |
| Connection lifecycle, backoff, generations | `ConnectionManagerTest`, `SubscriptionManagerTest` |
| mTLS failures are actionable | `TlsMaterialLoaderTest`, `HiveMqConnectionIT` |
| MQTT 5 properties, retained clear, 25 MB round trips | `PublishRoundTripIT`, `DraftFactoryTest`, `DraftValidatorTest`, `PublishServiceTest` |
| Environment isolation and reconnect resilience | `IsolationIT` |
| Full walk-through over mTLS with a PFX bundle, report wiring | `AppGraphIT`, `TreeIT` |
| Diagnostics without payloads, logging without secrets | `DiagnosticsReportTest`, `LoggingTest`, `FrameStallRecorderTest`, `CallbackRateRecorderTest` |
| Resident memory measurement | `ProcessMemoryTest` |

`IsolationIT` deserves a note: it runs two brokers, switches between them 20 times in 10 s under traffic while watching every revision and the workspace for mixed prefixes; checks that a draft from A never reaches B; pauses a broker until at least two reconnect attempts fail and checks backoff and re-subscription; kills a broker after 2,000 of a 20,000-topic retained burst, asserts the burst was really cut short, then publishes 1,000 fresh retained messages after the reconnect and checks that pre-crash topics stay, each new topic appears once and processed, callback and tree counts agree; and checks that Disconnect during reconnect stops all retries. The pause-based tests take about 75 s each because keep-alive (30 s) detects the dead link after about 45 s.

## Related pages

- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
- [Quickstart](../quickstart.md)
