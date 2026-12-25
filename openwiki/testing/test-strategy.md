---
type: testing
title: Testing and code quality
description: How MQTT Discover is tested and checked — the check task (Spotless/ktlint, detekt with a frozen baseline, unit and Compose UI tests), integration tests against HiveMQ CE, test fixtures, scaled wall-clock budgets, and which tests guard which invariant.
tags: [testing, junit, compose-ui, testcontainers, detekt, ktlint, quality]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-ae4ac769cf1f9e86b659c844
    resource: repo://CODING_STANDARDS.md
  - id: openwiki-source-3fd03c556bf1308f4572202b
    resource: repo://src/test/kotlin/app/mqttdiscover/AppGraphIT.kt
  - id: openwiki-source-44b03944dd17fb905952f830
    resource: repo://src/test/kotlin/app/mqttdiscover/IsolationIT.kt
  - id: openwiki-source-d8608458ea1c0d4deea13bff
    resource: repo://src/test/kotlin/app/mqttdiscover/mqtt/WillMessageIT.kt
  - id: openwiki-source-13d2bee8b248f421bbcbedff
    resource: repo://src/test/kotlin/app/mqttdiscover/testing/FakeMqttConnection.kt
  - id: openwiki-source-86c941c2b8c01c808d94b660
    resource: repo://src/test/kotlin/app/mqttdiscover/testing/HeldClock.kt
  - id: openwiki-source-e1d22badcb2d60ef5e3b8f46
    resource: repo://src/test/kotlin/app/mqttdiscover/testing/HiveMqTlsBroker.kt
  - id: openwiki-source-671761f5c7d8d340fbac3658
    resource: repo://src/test/kotlin/app/mqttdiscover/testing/PerfBudget.kt
  - id: openwiki-source-80abf5a22607da509dc0ae4d
    resource: repo://src/test/kotlin/app/mqttdiscover/testing/TcpProxy.kt
  - id: openwiki-source-7b6053d372670aa21d25f9e8
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/tour/TourInAppUiTest.kt
  - id: openwiki-source-ca4ade0c218e0d94f92460e6
    resource: repo://src/test/kotlin/app/mqttdiscover/workspace/WorkspaceIsolationIT.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Testing and code quality

## Commands

| Command | Runs |
| --- | --- |
| `./gradlew check` | `spotlessCheck` (ktlint), `detekt` and `test`; must pass before a commit |
| `./gradlew test` | Unit and Compose UI tests; excludes the `integration` tag |
| `./gradlew integrationTest` | Tests tagged `@Tag("integration")` (`*IT` classes) against Docker containers |
| `./gradlew test --tests 'app.mqttdiscover.diag.*'` | One package, as task briefs use |

Integration tests need Docker; each test and lifecycle method gets 3 minutes (JUnit default timeout on a separate thread) and the whole task 20 minutes, so a broker reply that never comes fails instead of hanging. Run `integrationTest` alone: parallel unit-test runs have made HiveMQ containers fail to start. Every test task runs with `-Djava.util.logging.manager=org.jboss.logmanager.LogManager`, like the app, and gets `expected.app.version` / `expected.hivemq.version` for build-info checks. Wall-clock budgets in tests go through `PerfBudget`, scaled by `-PperfBudgetFactor` (CI uses 10). The `test` task prints a failing test's message, causes and full stack on the console (CI shows only the console). `UiBridgeTest` "20_000 new top-level topics … under 50 ms" is timing-sensitive: rerun it on a busy machine before treating a failure as a regression. With `-q`, count results from `build/test-results/test/*.xml`. Load scenarios are not tests; see [Load harness and release gates](../operations/load-harness-and-release-gates.md). Mutation testing (`./gradlew pitest`, D52) is not part of `check`; see [Mutation testing](mutation-testing.md).

## Kinds of tests

- **Unit tests** use real components and fakes only at the network boundary. Coroutine code runs under `kotlinx-coroutines-test` with a `StandardTestDispatcher`, so time (flush intervals, backoff) is virtual. Note that `advanceUntilIdle` does not drive coroutines in `backgroundScope`; tests that need long-lived collectors either cancel children at the end or drive them with `runCurrent`.
- **Compose UI tests** (`runComposeUiTest`) render panes with fixed `UiRevision`/`StatusCounters` and assert visible copy, e.g. `StatusStripUiTest`, `TreePaneUiTest`, `InspectPaneUiTest`, `PublishPaneUiTest`, `OverloadUiTest`.
- **Integration tests** run the real HiveMQ client against `hivemq/hivemq-ce:2026.5` with mTLS.
- **Architecture tests.** `LayeringTest` scans the sources: `workspace` and `publisher` must not import `ui`, and only `WorkspaceRuntime` may call `connections.connect(` (D51, D53).
- **Tour UI tests** (`TourInAppUiTest`, `TourOverlayUiTest`) hold the Compose test clock once the tour starts and advance it after each step, (`testing/HeldClock.kt`: `holdClock`, `settle`), with a 150 s Compose test timeout and a 140 s JUnit `@Timeout` below it, so a hang fails with the thread stacks: the status strip's activity dot restarts a fade on every real-time flush, so on a slow CI agent the UI never went idle (0.4.0 release gates).

## Code quality (D20, `CODING_STANDARDS.md`)

- **Spotless + ktlint 1.8** (`intellij_idea` style, 140 columns, rules in `.editorconfig`); fix with `./gradlew spotlessApply`. Formatting-only commits go into `.git-blame-ignore-revs`.
- **detekt 2.0** (alpha; 1.23 can't read JVM 25 targets) with rules tuned in `config/detekt/detekt.yml`. `config/detekt/detekt-baseline.xml` freezes the findings from 2026-11-05: new code must not add findings, a touched baselined finding is fixed and the baseline regenerated in the same commit, and the baseline is never grown to hide one. Single findings are suppressed on the smallest element with a reason.
- Tests are written first, named as behavior sentences, use `@TempDir` and never the user's real config or logs; GUI checks use `runComposeUiTest` or headless `ImageComposeScene`, never OS input injection.

## Fixtures (`src/test/kotlin/app/mqttdiscover/testing`)

- `TestPki`: a throwaway CA that issues server and client certificates and writes them as PEM (PKCS#8, PKCS#1, SEC1, encrypted), PKCS#12 or JKS.
- `HiveMqTlsBroker`: HiveMQ CE with a client-auth-required TLS listener on 8883 and a plain listener on 1883 for helper publishers; options for retain availability, maximum QoS and fixed host ports. `pause`/`unpause` simulate a dead network link; `restart` (fixed ports only) is a graceful Docker restart and `crash` a kill-and-start; both keep the host ports, and neither keeps retained messages, because this broker configuration holds them in memory only.
- `FakeBroker` / `FakeMqttConnection`: an in-memory `MqttConnectionFactory` with scripted connect results (including the session-present flag), publish gates and loss injection; it records every connection, so workspace tests can check which tab talked to the broker.
- `TcpProxy`: a loopback TCP relay to a broker whose `breakConnections` resets every relayed connection without an MQTT DISCONNECT, so `WillMessageIT` can make the broker publish a Will.
- `PerfBudget`: wall-clock budgets scaled by `perf.budgetFactor`.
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
| Connection settings, persistent sessions, Last Will | `ConnectionOptionsTest`, `SessionSubscriptionLedgerTest`, `WillOptionsTest`, `PersistentSessionIT`, `WillMessageIT` |
| Workspaces: lifetimes, tabs, client-ID conflicts, shared limits, late results | `WorkspaceRegistryTest`, `WorkspaceRuntimeTest`, `WorkspaceIntentTest`, `ClientIdentityReservationsTest`, `WorkspaceIdentityGateTest`, `AppResourceBudgetTest`, `WorkspacePressureCoordinatorTest`, `WorkspaceTabsUiTest`, `WorkspaceHostUiTest`, `WorkspaceIsolationIT` |
| Hex/Base64 views and editing, payload files | `PayloadCodecTest`, `EncodedPayloadRowsTest`, `PayloadFilesTest`, `PayloadFileControllerTest`, `InspectPaneUiTest` |
| Recent sends and saved messages | `PublishRecallTest`, `SavedMessageStoreTest`, `SavedMessagesControllerTest`, `MessageLibraryUiTest`, `ProfilesEditingTest` |
| Profile import and export | `ProfileTransferTest`, `ProfileMergeTest`, `ProfileImportDialogUiTest` |
| Topic search | `TopicFilterTest`, `TopicFilterLoadTest`, `TreePaneUiTest` |
| mTLS failures are actionable | `TlsMaterialLoaderTest`, `HiveMqConnectionIT` |
| MQTT 5 properties, retained clear, 25 MB round trips | `PublishRoundTripIT`, `DraftFactoryTest`, `DraftValidatorTest`, `PublishServiceTest` |
| Environment isolation and reconnect resilience | `IsolationIT` |
| Full walk-through over mTLS with a PFX bundle in a workspace, report wiring | `AppGraphIT`, `TreeIT` |
| Diagnostics without payloads, logging without secrets | `DiagnosticsReportTest`, `LoggingTest`, `FrameStallRecorderTest`, `CallbackRateRecorderTest` |
| Resident memory measurement | `ProcessMemoryTest`, `ProcessMemorySamplerTest` |
| Transport and security per profile, WebSocket errors | `HiveMqConnectionFactoryTest`, `WebSocketHandshakeErrorTest`, `ProfileValidatorTest` |
| Topology byte budget, property retention | `TopologyCapacityTest`, `MetadataRetentionTest`, `RecordFootprintTest` |
| Tree multi-select, retained clear, copy latest | `TreeSelectionTest`, `TopicScopeTest`, `TreeActionsTest`, `RetainedClearServiceTest`, `RetainedClearIT`, `LatestCopyTest` |
| Painted rows look like Compose text | `RowPainterTest` |
| Changes view and diff | `TextDiffTest`, `CompareJobsTest`, `SelectionBaseTest`, `ChangesViewUiTest` |
| JSON Lines and Markdown export | `JsonLinesExporterTest`, `ExportMarkdownTest`, `ExportNamesTest`, `ExportControllerTest`, `ExportDialogUiTest` |
| UI seams: view commands, inspected topic, publish module, saved settings, layering | `WorkspaceViewTest`, `InspectControllerTest`, `PublishingTest`, `SavedSettingsTest`, `WorkspaceScreensTest`, `LayeringTest` |
| State-owner thread ownership | `StateOwnerThreadTest` |
| JSON folding and wrap to width | `JsonBlocksTest`, `JsonFoldsTest`, `RowWrapTest`, `JsonFoldingUiTest`, `PayloadWrapUiTest` |
| Tree columns and compact layout | `TreeColumnsTest`, `TreeColumnsStateTest`, `TreeMenuUiTest`, `InspectLayoutTest` |
| Themes | `ThemeTest`, `ThemeChoiceTest`, `ThemeSwitchUiTest` |
| First start and tour | `TourControllerTest`, `TourCardPlacementTest`, `TourOverlayUiTest`, `TourInAppUiTest`, `SampleBrokerTest`, `TourWorkspaceTest` |
| Release update hint | `ReleaseUpdateServiceTest` |
| Window geometry diagnostic, HiDPI scale | `WindowGeometryLogTest`, `DisplayScaleTest` |

`IsolationIT` deserves a note: it runs two brokers, switches between them 20 times in 10 s under traffic while watching every revision and the workspace for mixed prefixes; checks that a draft from A never reaches B; pauses a broker until at least two reconnect attempts fail and checks backoff and re-subscription; kills a broker after 2,000 of a 20,000-topic retained burst, asserts the burst was really cut short, then publishes 1,000 fresh retained messages after the reconnect and checks that pre-crash topics stay, each new topic appears once and processed, callback and tree counts agree; and checks that Disconnect during reconnect stops all retries. The pause-based tests take about 75 s each because keep-alive (30 s) detects the dead link after about 45 s.

`WorkspaceIsolationIT` is its workspace counterpart: two tabs of one app on the same HiveMQ CE broker and the same topics. A send from tab A while tab B is selected only creates A's operation, recall entry and result; A's retained-clear batch and subtree export contain only A's work; after a broker restart both tabs recover on their own and keep their client-ID leases; and cancelling a password prompt in one tab leaves the other connected. `WorkspaceIntentTest` does the same against the fake broker, including a late publish completion after the selected tab changed.

## Related pages

- [Load harness and release gates](../operations/load-harness-and-release-gates.md)
- [Quickstart](../quickstart.md)
- [Versioning, release and CI](../operations/release-and-ci.md)
- [Mutation testing](mutation-testing.md)
