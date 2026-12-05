# MQTT Everyday Features and Multiple Workspaces Implementation Plan

> Execution uses subagents. Run the tests and static checks at each step. The requested review is one pass over the complete feature branch at the end.

**Goal:** Add the five P1 feature groups identified in the repository audit and support independent, simultaneously connected workspaces; retain the remaining findings in a separate follow-up backlog.

**Architecture:** Extract the existing connection-and-inspection graph into a workspace-owned runtime while retaining shared application services. Deliver the P1 features against that boundary, then enable multiple workspace tabs with application-wide resource accounting. Keep the existing Kotlin, Compose Desktop, HiveMQ client, Jackson, and coroutine stack.

**Tech Stack:** Existing JDK 25, Kotlin, Compose Desktop, HiveMQ MQTT Client 1.4.1, Jackson, JUnit/Compose UI tests, and Testcontainers. No new runtime dependency is assumed.

**Spec:** [Proposed feature and workspace design](../specs/2026-12-05-mqtt-everyday-features-and-workspaces-design.md). Read it together with this plan; its unapproved defaults remain proposals.

**Spec basis:** The user's December 5 request selects all five P1 groups plus simultaneous workspaces. Existing behavior is grounded in the local checkout at commit `7dba95a`, version `0.1.1`. The November specification and decision log provide constraints; the proposed extensions below require their corresponding design/mockup updates before implementation.

**Status:** Implementation started on December 5, 2026. Checkboxes record finished items on `feat/everyday-workspaces`. New settings and limits are branch targets. Acceptance and measured capacity remain open until the end-of-plan review.

## 1. Scope and delivery order

| Workstream | Deliverable | Order and dependency |
| --- | --- | --- |
| Foundation | Workspace-owned runtime behind the current single-workspace interface | First; prevents later features depending on application-wide mutable state |
| P1 topic discovery | Search/filter the observed topic tree | First visible improvement after foundation |
| P1 payload tools | Hex/Base64 inspection and editing; raw payload load/save | Defines byte-preserving content shared by Will and saved messages |
| P1 reusable publishing | Recent sent-message recall and explicitly saved named messages | After payload model |
| P1 connection controls | Keepalive/timeouts/reconnect settings, clean-session controls, session expiry, Last Will | After payload model; includes correct persistent-session behavior |
| P1 profile transfer | Selected-profile export and validated import/merge | After the expanded profile schema is stable |
| P2 simultaneous workspaces | Independent tabs, simultaneous connections, isolated operations, shared process limits | Final architectural feature; foundation already established |
| Release verification | Regression, broker tests, measured memory/latency, guides and README | Required before calling the whole scope complete |

Each workstream should be a separately reviewable branch or PR. Within it, use one conventional commit per testable task, following the repository rules. Do not mix the unrelated current untracked files into any commit.

## 2. Current implementation to preserve

The following are existing features, not implementation tasks: multiple saved profiles; profile duplication; per-subscription and per-publish QoS 0/1/2; multiple filters; MQTT 5 and 3.1.1; TCP/WebSocket and TLS/mTLS; username/password prompting; reconnect and resubscribe; bounded history; pinned inspection; JSON formatting and payload search; copy-to-publisher; text comparison; JSON Lines export; selected/subtree retained clearing.

Useful source anchors:

- [Current composition root](../../../src/main/kotlin/app/mqttdiscover/AppGraph.kt): one connection manager, state owner, publisher, comparison worker, and exporter.
- [Connection replacement](../../../src/main/kotlin/app/mqttdiscover/mqtt/ConnectionManager.kt): starting a connection currently ends the old session.
- [Live subscription wiring](../../../src/main/kotlin/app/mqttdiscover/ui/App.kt): add/remove are exposed; live edit UI is follow-up scope.
- [Payload draft model](../../../src/main/kotlin/app/mqttdiscover/publisher/PublisherDraft.kt): Text or Original bytes.
- [Memory ledger](../../../src/main/kotlin/app/mqttdiscover/runtime/PayloadLedger.kt): identity-based accounting shared among holders within the current workspace.
- [Fixed connection settings](../../../src/main/kotlin/app/mqttdiscover/mqtt/HiveMq5Connection.kt): clean start, expiry zero, keepalive 30 seconds.
- [Current export](../../../src/main/kotlin/app/mqttdiscover/export/ExportLines.kt): already writes text and binary bytes with metadata.

## 3. Design contract

Read the [companion proposed design](../specs/2026-12-05-mqtt-everyday-features-and-workspaces-design.md) before implementing a task. It defines workspace lifecycle, topic filtering, byte representations, recent versus named messages, advanced connection and Will settings, migration/import rules, and process-wide budgets. References below to sections 3.3–3.9 mean sections of that design. These choices remain proposed until reviewed; Task 1 records the adopted decisions.

## Global Constraints

- MQTT callbacks only offer to ingress; state mutations and snapshots remain on the workspace state owner.
- Bind every asynchronous operation to its workspace, intent revision, and where applicable generation/connection attempt. Tab selection is never its destination lookup.
- `Payload` stays immutable. No payload, password, key material, or MQTT property values in logs.
- Preserve verified TLS host/certificate checks and the existing explicit transport/security selection.
- Preserve the painted-row renderer, 1,000,000-byte edit limit, 26,214,400-byte message limit, and 250 ms default UI cadence with the existing maximum of 1,000 ms.
- Update the layout mockup and specification before introducing visible UI. Record new adopted decisions and supersessions; do not rewrite historical evidence.
- Specifically supersede the one-environment restriction and D7's forced clean-session policy for opt-in settings. Existing profiles keep old defaults.
- Run tests/probes with temporary configuration and state directories. Do not use the user's real profiles/logs or OS input automation.
- Use existing dependencies unless a measured limitation justifies a reviewed change. Do not upgrade HiveMQ merely to obtain an assumed API.

## Review Focus

Five cross-cutting failures require explicit regression coverage:

1. A file dialog or deferred result completes after selecting/closing another workspace: it applies only to its captured live owner, or is discarded. Tasks 5, 6, 8, 12, 16.
2. Two workspaces have equal local generation/receive IDs or identical client IDs: local identifiers never cause cross-routing; an atomic identity reservation covers simultaneous Connects and recovery. Credential copies for a live attempt survive cache invalidation after profile replacement. Tasks 2, 9, 12, 15, 16.
3. Hex/Base64, malformed UTF-8, and empty payloads: conversion preserves bytes or rejects input atomically; it never substitutes replacement characters. Tasks 4–6.
4. Persistent sessions survive network loss and broker restart: session-present drives reconciliation; no automatic outbound replay or duplicated unchanged subscriptions is introduced. Tasks 9–11.
5. Multiple busy or pinned workspaces exhaust shared limits: accounting remains bounded; counters/notices identify loss; close/cancel returns every reservation. Tasks 14, 16, 17.

## 6. Implementation tasks

All source paths below are absolute. Existing tests are extended rather than replaced. Each task follows the same cycle: add the named assertions, run the focused test and observe the expected failure, implement the defined interface/behavior, rerun it, then run the appropriate integration checks and commit. Do not label a task complete from an old test report.

### Task 1: Adopt the reviewed design and UI contract

**Files:** Modify `mockup/layout-mockup.html`, `mqtt-discover-design-spec.md`, and `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md`. Add focused design documents under `docs/superpowers/specs/` for the six feature groups.

**Interfaces:** Produces the approved behavior and defaults in sections 3–4 of the companion design. This task changes documentation/mockups only.

- [x] Show the proposed search field, payload modes/file actions, Recent/Saved messages, advanced connection/Will controls, import preview, and workspace tabs in the existing mockup.
- [x] Confirm the concrete layouts and remaining proposed choices in the requested final review. (Approved by the user, 2026-12-05.)
- [x] Record the selected approach and explicit replacements for one-environment/D7 behavior. Carry forward existing D14 QoS feedback semantics.
- [x] Create per-workstream execution plans from tasks below without changing their interfaces silently. Commit the agreed documents.

**Exit:** Each visible addition has an agreed mockup/spec; the remaining P2 items exist in the linked follow-up backlog.

### Task 2: Extract a workspace runtime while retaining one visible workspace

**Files:** Create `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt`, `WorkspaceId.kt`, and `WorkspaceIntent.kt` in that directory. Modify `src/main/kotlin/app/mqttdiscover/AppGraph.kt`, `src/main/kotlin/app/mqttdiscover/ui/App.kt`, and the existing AppGraph integration tests. Add `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt`.

**Interfaces:** `WorkspaceId(value: String)`; `WorkspaceIntent(workspaceId: WorkspaceId, generation: Generation, attemptId: Long?, revision: Long)`; `WorkspaceRuntime(id: WorkspaceId, profileId: String, ...)` owns the current connection/subscription/runtime/publisher/compare/export objects, a child scope, and `suspend fun close()`. ConnectionManager exposes a read-only attempt ID. `AppGraph` retains profile storage, shared secrets, process diagnostics, and application resources. The UI receives an explicit workspace instead of resolving a global active connection. All later deferred controllers consume WorkspaceIntent from this task; attemptId is null only for actions such as local draft/file editing that are not tied to a transport.

- [x] **Step 1: Write the failing behavioral tests**, including `equalLocalIdsStayIsolatedAndCloseReleasesOnlyOneWorkspace` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(listOf("a/topic"), aTopics); assertEquals(listOf("b/topic"), bTopics); assertTrue(bScope.isActive)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*WorkspaceRuntimeTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: two constructed runtimes with equal `Generation(1)` and receive ID `1` keep separate trees/drafts; cancelling one leaves the other's job active. Use injected fake connections and temporary config.
- [x] Move wiring without changing the existing one-workspace UX; do not enable multiple tabs yet.
- [x] Mint a fresh WorkspaceId for every runtime lifetime; never reuse it after close. Intent revisions increase monotonically and clear/reset invalidates existing intents without recycling a revision. Test close/reopen of the same profile with a late completion from its former workspace.
- [x] Move selection, payload query/view mode, tab choice, notices, and export dialog controller into workspace-owned UI state so they survive later tab changes.
- [x] Run `./gradlew test --tests '*WorkspaceRuntimeTest*'` and `./gradlew integrationTest --tests '*AppGraphIT*'` separately: the regular test task excludes integration-tagged tests. Run the existing full unit/UI suite before the refactor commit.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*WorkspaceRuntimeTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Existing features behave as before, with explicit workspace ownership and complete close cleanup.

### Task 3: Add topic search and a filtered tree projection

**Files:** Create `src/main/kotlin/app/mqttdiscover/runtime/TopicFilter.kt`; modify `src/main/kotlin/app/mqttdiscover/runtime/StateOwner.kt`, `UiBridge.kt`, `UiRevision.kt`, and `TopicIndex.kt` in the same directory; modify `src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt`. Add corresponding `TopicFilterTest.kt` and extend `TreePaneUiTest.kt`.

**Interfaces:** `TopicQuery(text: String, revision: Long)`; `StateOwner.setTopicQuery(text: String)`; `TopicFilter.matches(path: String, query: String): Boolean`; `UiRevision` gains query revision and match count. Use topology changes, rather than every payload update, to invalidate path matches.

- [x] **Step 1: Write the failing behavioral tests**, including `matchingCollapsedDescendantAppearsWithoutChangingExpansion` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertTrue(filteredPaths.contains("plant/line/temperature")); assertEquals(originalExpanded, expandedAfterClear)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*TopicFilterTest*' --tests '*TreePaneUiTest*' --tests '*UiBridgeTest*' --tests '*TreeActions*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: collapsed descendant matches; mixed case; empty topic levels and literal `+/#` characters in query; ancestor context; zero results; arriving matching topic; obsolete query result; clear query restores expansion and inspector selection.
- [x] Keep search a projection. Counters, export scope, and retained-clear scope continue to use real topic paths, not a filtered-row count or an inferred broker namespace.
- [x] Run `./gradlew test --tests '*TopicFilterTest*' --tests '*TreePaneUiTest*' --tests '*UiBridgeTest*' --tests '*TreeActions*'`.
- [x] Measure search over 100,000 topics while receiving traffic. Record handoff latency and allocations; use chunked owner scans if a full scan delays the next handoff beyond one second.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*TopicFilterTest*' --tests '*TreePaneUiTest*' --tests '*UiBridgeTest*' --tests '*TreeActions*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** A user can find an observed topic without expanding its ancestors manually; clearing search restores navigation.

### Task 4: Introduce byte-preserving codecs and editor semantics

**Files:** Create `src/main/kotlin/app/mqttdiscover/payload/PayloadCodec.kt`; modify `src/main/kotlin/app/mqttdiscover/publisher/PublisherDraft.kt`, `DraftValidator.kt`, `DraftFactory.kt`; modify `src/main/kotlin/app/mqttdiscover/ui/publish/PublisherController.kt` and `PublishPane.kt`. Add `src/test/kotlin/app/mqttdiscover/payload/PayloadCodecTest.kt` and extend draft/controller tests.

**Interfaces:** `PayloadEncoding { JSON, TEXT, HEX, BASE64 }`; `PayloadCodec.decode(text: String, encoding: PayloadEncoding, maxBytes: Int): DecodeResult`, returning immutable `Payload` or a field error; `PayloadCodec.encode(payload: Payload, encoding: PayloadEncoding): EncodeResult`, declining invalid UTF-8 for Text/JSON. Drafts track display representation separately from authoritative decoded bytes.

- [x] **Step 1: Write the failing behavioral tests**, including `invalidNewEncodingDisablesSendWithoutReusingOldBytes` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertFalse(canSendAfterInvalidEdit); assertEquals(0, networkPublishCalls)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*PayloadCodecTest*' --tests '*DraftValidatorTest*' --tests '*DraftFactoryTest*' --tests '*PublisherControllerTest*' --tests '*PublishPaneUiTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Assertions include `decode("00 ff 7f", HEX) == bytes(0,255,127)`, `decode("AP9/", BASE64)` yields the same bytes, and empty input yields size zero. These denote byte-content equality, not object equality.
- [x] Reject odd Hex digits, bad padding, URL-safe Base64, invalid UTF-8 conversion, and decoded payloads of 1,000,001 bytes; accept exactly 1,000,000. Validate before allocating an unbounded decoded buffer. Editing a valid draft into invalid Hex must set canSend=false and must never send the previous decoded content.
- [x] Switching representations is an explicit conversion; unsuccessful conversion leaves the draft unchanged. Preserve property bytes and duplicate user properties.
- [x] Generate compact Hex and standard padded Base64 in editors; accept bounded whitespace on input without inserting enough whitespace during conversion to exceed the editor's own maximum-size limit.
- [x] Run `./gradlew test --tests '*PayloadCodecTest*' --tests '*DraftValidatorTest*' --tests '*DraftFactoryTest*' --tests '*PublisherControllerTest*' --tests '*PublishPaneUiTest*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*PayloadCodecTest*' --tests '*DraftValidatorTest*' --tests '*DraftFactoryTest*' --tests '*PublisherControllerTest*' --tests '*PublishPaneUiTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Editing Hex/Base64 sends decoded bytes, with correct byte counts and existing zero-byte/retain semantics.

### Task 5: Add virtualized Hex/Base64 inspection

**Files:** Create `src/main/kotlin/app/mqttdiscover/payload/EncodedPayloadRows.kt`; modify `src/main/kotlin/app/mqttdiscover/ui/inspect/PayloadViewer.kt`, `InspectPane.kt`, and payload-view jobs/models. Add `src/test/kotlin/app/mqttdiscover/payload/EncodedPayloadRowsTest.kt`; extend headless viewer tests.

**Interfaces:** `EncodedPayloadRows(source: ByteSource, encoding: PayloadEncoding)` exposes `rowCount: Int`, `fun rowText(index: Int): String`, and raw-byte offset per row. It supports Hex/Base64 only and uses the existing painter.

- [x] **Step 1: Write the failing behavioral tests**, including `base64FinalRowPadsCorrectlyWithoutWholePayloadExpansion` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals("AQ==", finalEncodedRow); assertTrue(largestInputSliceBytes <= 48)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*EncodedPayloadRowsTest*' --tests '*InspectPaneUiTest*' --tests '*RowPainterTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: every byte value 0–255; input lengths 0,1,2,3,47,48,49; correct final Base64 padding; no full payload-size representation allocation; stale selection rejected.
- [x] Add representation choices without conflating them with the existing Raw/Formatted/Changes comparison mode. Changes remains a text-comparison feature and explains unsupported binary input.
- [x] Run `./gradlew test --tests '*EncodedPayloadRowsTest*' --tests '*InspectPaneUiTest*' --tests '*RowPainterTest*'`; extend `viewerProbe` to scroll both representations of a 25 MB payload.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*EncodedPayloadRowsTest*' --tests '*InspectPaneUiTest*' --tests '*RowPainterTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Binary content can be inspected at the current maximum payload size without whole-payload text expansion or painter regressions.

### Task 6: Add raw payload file operations

**Files:** Create `src/main/kotlin/app/mqttdiscover/payload/PayloadFiles.kt`; modify workspace UI wiring, `PublisherController.kt`, `PublishPane.kt`, and `InspectPane.kt` at their paths above. Add `src/test/kotlin/app/mqttdiscover/payload/PayloadFilesTest.kt` and extend controller tests.

**Interfaces:** `suspend fun loadRaw(path: Path, maxBytes: Int): Payload`; `suspend fun saveRaw(path: Path, source: ByteSource): Unit` with cancellation. UI captures WorkspaceIntent before invoking a chooser; `PublisherController.replacePayload(payload: Payload, encoding: PayloadEncoding, expectedIntent: WorkspaceIntent): Boolean` returns false without mutation for an obsolete owner/intent.

- [x] **Step 1: Write the failing behavioral tests**, including `staleFileLoadAfterDraftEditDoesNotReplaceDraft` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(draftBeforeCompletion, draftAfterCompletion); assertEquals(0, networkPublishCalls)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*PayloadFilesTest*' --tests '*PublisherControllerTest*' --tests '*InspectPaneUiTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: byte-exact round trip; zero-byte file; 26,214,400-byte boundary; growing oversized file; denied read/write; disk-full simulation; cancelled chooser; cancellation mid-write; stale load after draft edit/tab close.
- [x] Read within a bounded allocation/reservation; keep large files as Original payloads. Save original bytes, regardless of what representation is displayed.
- [x] Use injected chooser callbacks for UI tests; no desktop input automation. Run focused `PayloadFilesTest`, controller, and inspector UI tests.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*PayloadFilesTest*' --tests '*PublisherControllerTest*' --tests '*InspectPaneUiTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Load/save is explicit and atomic, and cannot change another workspace or publish automatically.

### Task 7: Add bounded recent-send recall

**Files:** Create `src/main/kotlin/app/mqttdiscover/publisher/PublishRecall.kt`; modify `PublishService.kt`, `PublishOperation.kt`, and `src/main/kotlin/app/mqttdiscover/ui/publish/PublisherController.kt`. Add `src/test/kotlin/app/mqttdiscover/publisher/PublishRecallTest.kt`.

**Interfaces:** `RecallEntry` stores operation ID, original destination profile, immutable content when retained, encoding, and availability/status; `PublishRecall.recordAccepted(...)`, `get(id)`, and `clear()` expose bounded state. `PublisherController.loadRecall(id)` loads through the same revision/discard path as file replacement.

- [x] **Step 1: Write the failing behavioral tests**, including `acceptedDraftIsImmutableAndRecallIsNeverSend` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertContentEquals(sentBytes, recalledBytes); assertEquals(1, callsBeforeRecall); assertEquals(callsBeforeRecall, callsAfterRecall)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*PublishRecallTest*' --tests '*PublishServiceTest*' --tests '*PublisherControllerTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: accepted immutable snapshot survives later edits; blocked sends create no entry; broker refusal is labeled; ordered properties round-trip; 51st entry evicts oldest; 16 MiB cap works across workspaces; oversized entry keeps metadata without recall content.
- [x] Recalling never invokes Send. Changing topic/profile afterward requires normal validation and current connection binding.
- [x] Run `./gradlew test --tests '*PublishRecallTest*' --tests '*PublishServiceTest*' --tests '*PublisherControllerTest*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*PublishRecallTest*' --tests '*PublishServiceTest*' --tests '*PublisherControllerTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Common commands can be reloaded and edited without resending or persisting traffic automatically.

### Task 8: Add explicitly saved named messages

**Files:** Create `src/main/kotlin/app/mqttdiscover/publisher/SavedMessageStore.kt` and `SavedMessage.kt`; add `src/main/kotlin/app/mqttdiscover/ui/publish/SavedMessagesPane.kt`; extend `ConfigLocation.kt` at its existing profile package path. Add store and UI tests in the matching test packages.

**Interfaces:** `SavedMessage(id, profileId, name, topic, payload, encoding, qos, retain, properties)` is a versioned transfer-safe data record; `SavedMessageStore.loadIndex()`, `load(id)`, `save(message)`, `delete(id)`, and `rename(id,name)` use atomic writes and bounded parsing. Keep mutable store ownership at application level, with explicit per-profile queries.

- [x] **Step 1: Write the failing behavioral tests**, including `savedBinaryMessageSurvivesRestartWithOrderedProperties` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertContentEquals(savedBytes, loadedBytes); assertEquals(orderedDuplicateProperties, loadedProperties)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*SavedMessageStoreTest*' --tests '*SavedMessagesPaneUiTest*' --tests '*PublisherControllerTest*' --tests '*LoggingTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: restart preserves an explicitly saved message; byte/property equality including duplicate properties; per-profile filtering; unique IDs; overwrite/discard decisions; 1 MB payload/32 MiB library caps; malformed/future schema; interrupted save leaves previous data.
- [x] Provide Save current, Load, Rename, and Delete. Loading populates only the captured workspace. Recent sends remain session-only.
- [x] Profile deletion offers an explicit keep/delete decision for its saved messages; importing profiles does not copy or overwrite this separate library. (Decided instead: deleting a profile deletes its saved messages, D37.)
- [x] Run focused store/UI/controller tests and the logging secret-redaction tests.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*SavedMessageStoreTest*' --tests '*SavedMessagesPaneUiTest*' --tests '*PublisherControllerTest*' --tests '*LoggingTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Named reusable publishes survive restart through explicit saves, independently of received-message history.

### Task 9: Add connection settings, schema defaults, and adapter mapping

**Files:** Create `src/main/kotlin/app/mqttdiscover/profiles/ConnectionOptions.kt` and `src/main/kotlin/app/mqttdiscover/mqtt/SecretIdentity.kt`; modify `EnvironmentProfile.kt`, `ProfilesDocument.kt`, `ProfileValidator.kt`, `ProfileStore.kt` in the profiles package; modify both HiveMQ adapters, `HiveMqConnectionFactory.kt`, `ConnectionManager.kt`, `SessionSecrets.kt`, and the profiles dialog/state. Extend profile, factory, connection-manager, secret-cache, and UI tests.

**Interfaces:** `ConnectionOptions` carries section 3.7 fields; defaults preserve today's behavior. `ConnectionAttemptMode { EXPLICIT, RECOVERY }` derives attempt-time clean-start semantics. `BackoffPolicy` is constructed from the frozen options of the connected profile. `ConnectResult.Connected` adds `sessionPresent: Boolean` and supported effective negotiated values.

- [x] **Step 1: Write the failing behavioral tests**, including `profileIdentityChangeInvalidatesFutureSecretsButKeepsRecoveryCopy` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertNull(newIdentityCachedSecret); assertContentEquals(originalSecret, liveRecoveryCopy); assertTrue(disposedAttemptCopy.all { it == '\u0000' })
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*ConnectionOptionsTest*' --tests '*SecretIdentityTest*' --tests '*ProfileStoreTest*' --tests '*HiveMqConnectionFactoryTest*' --tests '*ConnectionManagerTest*' --tests '*ProfilesDialogUiTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: v1/v2 migration into schema 3; future internal schema rejected without overwrite; default values unchanged; every numeric lower/upper boundary; invalid max delay; reconnect disabled; exact retry count/backoff; option edits do not mutate a live/recovering attempt.
- [x] Add SecretIdentity-derived cache entries and defensively owned attempt-secret copies. Test endpoint/username/key-reference replacement under the same profile ID: the next explicit connect prompts for new credentials, the old recovering attempt keeps its old owned copies, and final disposal zeroes only those owned copies. Display-only profile renaming does not invalidate authentication identity.
- [x] Map every setting to the pinned adapter API; remove all remaining hardcoded conflicting keepalive/timeout values. Propagate timeout to the manager as well as transport builders.
- [x] Add UI summaries that distinguish configured values and negotiated values when they differ.
- [x] Run focused profile/factory/manager/UI tests, then `./gradlew integrationTest --tests '*HiveMqConnectionIT*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*ConnectionOptionsTest*' --tests '*SecretIdentityTest*' --tests '*ProfileStoreTest*' --tests '*HiveMqConnectionFactoryTest*' --tests '*ConnectionManagerTest*' --tests '*ProfilesDialogUiTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Saved advanced settings affect the intended attempt while migrated profiles retain their behavior.

### Task 10: Implement resumed-session subscription reconciliation

**Files:** Create `src/main/kotlin/app/mqttdiscover/mqtt/SessionSubscriptionLedger.kt`; modify `SubscriptionManager.kt`, connection state/results and adapter wiring in that package. Extend `SubscriptionManagerTest.kt`; add `PersistentSessionIT.kt` in the matching MQTT test package.

**Interfaces:** `SessionSubscriptionLedger` records known successful grants/removals by broker identity and client ID within a workspace. `SubscriptionKnowledge` contains known grants and pending removals, or explicitly Unknown; `reconcile(desired: List<SubscriptionSpec>, sessionPresent: Boolean, knowledge: SubscriptionKnowledge): SubscriptionDelta` returns subscribes, unsubscribes, and unchanged known grants. `SubscriptionDelta` never treats unknown server filters as confirmed removed. Deliver CONNACK context and the usable connection together to SubscriptionManager, rather than racing independent connection/state flows; resetAll must not erase the ledger needed for recovery.

- [x] **Step 1: Write the failing behavioral tests**, including `resumedKnownSessionDoesNotResubscribeUnchangedFilters` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(emptyList(), subscribeCallsAfterResume); assertEquals(expectedKnownGrants, visibleActiveGrants)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*SessionSubscriptionLedgerTest*' --tests '*SubscriptionManagerTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Test all four policies in section 3.7. Preserve D27 refusal handling and pending removals across automatic reconnect.
- [x] Broker tests: persistent client disconnects, publisher sends QoS 1 while it is offline, resume receives it; fresh-session control does not receive that offline queue; server restart/expiry returns to full subscription establishment; unchanged resumed filters are not resubscribed.
- [x] Verify explicit fresh start versus automatic recovery with nonzero expiry. Test both MQTT 5 and 3.1.1. Do not count local history preservation as proof of broker persistence.
- [x] Run `./gradlew test --tests '*SubscriptionManagerTest*' --tests '*SessionSubscriptionLedgerTest*'` and `./gradlew integrationTest --tests '*PersistentSessionIT*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*SessionSubscriptionLedgerTest*' --tests '*SubscriptionManagerTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Persistent broker sessions work without implying a durable outbound queue or complete server subscription inventory.

### Task 11: Add Last Will settings and broker behavior tests

**Files:** Create `src/main/kotlin/app/mqttdiscover/profiles/WillOptions.kt`; modify profile validation/UI and both HiveMQ adapters. Add `src/test/kotlin/app/mqttdiscover/mqtt/WillMessageIT.kt` and validator/UI tests.

**Interfaces:** `WillOptions(enabled, topic, payload, encoding, qos, retain, properties, delaySeconds)` stores immutable bytes. Will validation reuses payload/property rules but validates at connect time, including size and protocol restrictions.

- [x] **Step 1: Write the failing behavioral tests**, including `mqtt3RejectsMqtt5WillDelayWithoutDroppingItSilently` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertTrue(validationErrors.containsKey("will.delaySeconds")); assertEquals(unchangedWill, profileAfterRejectedSave.will)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*WillOptionsTest*' --tests '*ProfilesDialogUiTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: disabled Will maps to no Will; enabled empty payload remains zero bytes; wildcard topic rejected; binary bytes preserved; MQTT 3 refuses MQTT 5-only fields; unsigned delay bounds validated.
- [x] Broker observer verifies a normal disconnect produces no Will, abrupt transport loss produces it, retained Will behaves as configured, and MQTT 5 delay/session-expiry interactions match the broker response.
- [x] Use a test-only transport-break hook or disposable proxy; never add a production Force publish Will action.
- [x] Run focused validator/UI tests and `./gradlew integrationTest --tests '*WillMessageIT*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*WillOptionsTest*' --tests '*ProfilesDialogUiTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Users can test normal availability/Will behavior with explicit settings and truthful protocol limits.

### Task 12: Implement selected-profile transfer and merge

**Files:** Create `src/main/kotlin/app/mqttdiscover/profiles/ProfileTransfer.kt` and `ProfileMerge.kt`; add `src/main/kotlin/app/mqttdiscover/ui/profiles/ProfileImportDialog.kt`; modify profile store/dialog/wiring. Add transfer/merge/UI tests in the matching test packages.

**Interfaces:** `ProfileTransfer.read(path): ProfileImportPreview`; `write(path, profiles)` writes the versioned export envelope; `ProfileMerge.preview(existing, imported)` identifies conflicts and captures baseDocumentRevision; `apply(existing, preview, choices): ProfilesDocument` returns an entirely validated result only against that revision. `ImportChoice { KEEP, REPLACE, COPY }` is keyed by preview item identity, not display name. The application profile repository serializes commits; a changed document revision rebuilds the preview before applying choices.

- [x] **Step 1: Write the failing behavioral tests**, including `importReplacementDoesNotConnectOrReuseOldEndpointCredentials` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(0, connectionFactoryCalls); assertNull(replacementIdentityCachedSecret); assertEquals(unrelatedProfiles, preservedProfiles)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*ProfileTransferTest*' --tests '*ProfileMergeTest*' --tests '*ProfileStoreTest*' --tests '*ProfileImportDialogUiTest*' --tests '*LoggingTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: v1/v2 compatibility/defaults; new settings round-trip; path strings preserved across platforms; no credentials/key contents; unknown format/version; duplicate IDs; 16 MiB/100-profile caps; missing certificate paths; conflict rename/ID generation.
- [x] Assert cancelled preview and failed save leave the original document unchanged. Replacement of an open profile leaves its established connection untouched. Import makes zero connection-factory calls.
- [x] Test an intervening profile/workspace-descriptor edit while import preview is open: Apply reports a stale preview and recomputes conflicts; it cannot overwrite that edit using the old document snapshot.
- [x] Persist only after the user applies the reviewed selection, then update open-workspace saved-config notices through the profile repository. Route replacements through the same authentication-identity invalidation as ordinary profile edits; imported endpoint changes must not reuse cached passwords for the old endpoint.
- [x] Run focused transfer/merge/store/UI tests; extend `LoggingTest` so imported data is not logged through exception or model dumps.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*ProfileTransferTest*' --tests '*ProfileMergeTest*' --tests '*ProfileStoreTest*' --tests '*ProfileImportDialogUiTest*' --tests '*LoggingTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Profiles can move between installations without replacing unrelated configuration or initiating network activity.

### Task 13: Add the workspace registry and descriptor persistence

**Files:** Create `src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRegistry.kt` and `WorkspaceDescriptor.kt`; modify `AppGraph.kt`, `ProfilesDocument.kt`, profile-session integration, and their tests.

**Interfaces:** `WorkspaceRegistry.open(profileId): OpenResult`, `select(id)`, `suspend close(id)`, `get(id)`, and observable descriptors/selected ID. `OpenResult` is Opened, AlreadyOpen, CapacityReached, or MissingProfile. `WorkspaceDescriptor` stores only workspace ID and profile association; no live runtime objects or messages.

- [x] **Step 1: Write the failing behavioral tests**, including `openingAndSelectingBDoesNotDisconnectA` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertFalse(aConnection.disconnected); assertTrue(bExists); assertEquals(bId, selectedWorkspaceId)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*WorkspaceRegistryTest*' --tests '*WorkspaceRuntimeTest*' --tests '*ProfileStoreTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: open A/open B/select A leaves B alive; opening A again focuses it; fifth open is refused at the proposed cap; closing selected tab chooses the adjacent remaining one; last close yields the empty state.
- [x] Migrate `lastActiveProfileId` into a single restored disconnected workspace. New descriptors restore disconnected with zero history; ignore missing profile references with a recoverable notice.
- [x] Add lifecycle ordering: mark Closing, reject new intents, cancel jobs, disconnect, release owner state, stop the owner thread, remove descriptor. Closing is idempotent.
- [x] Run registry/runtime/profile-store tests before exposing the registry through visible tabs.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*WorkspaceRegistryTest*' --tests '*WorkspaceRuntimeTest*' --tests '*ProfileStoreTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Multiple runtimes can coexist with deterministic lifecycle and backward-compatible startup.

### Task 14: Enforce process-wide resource admission and cleanup

**Files:** Create `src/main/kotlin/app/mqttdiscover/workspace/AppResourceBudget.kt` and `WorkspacePressureCoordinator.kt`; modify ledgers, ingress, topic admission, history, payload/compare/file workers, recall, and saved-message cache at their paths above. Add budget/concurrency tests and extend runtime/governor/overload tests.

**Interfaces:** `ResourceKind` covers storage bytes, ingress bytes/count, history count, exact-topic count, structure bytes, and transient bytes. `AppResourceBudget.tryReserve(workspaceId, kind, amount): Reservation?`; `Reservation.close()` releases once. `WorkspacePressureCoordinator.requestReclaim(requester, bytes)` posts bounded reclaim requests to other owners. `PayloadLedger` uses `tryRetain...` for first holds and returns failure without partial accounting; existing holds add references at zero additional byte cost.

- [x] **Step 1: Write the failing behavioral tests**, including `parallelReservationsNeverExceedOneProcessBudget` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertTrue(peakReservedBytes <= 536_870_912L); assertEquals(0L, reservedBytesAfterAllClose)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*AppResourceBudgetTest*' --tests '*WorkspacePressureCoordinatorTest*' --tests '*PayloadLedgerTest*' --tests '*MemoryGovernorTest*' --tests '*IngressQueueTest*' --tests '*OverloadOutcomesTest*' --tests '*PublisherControllerTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Tests: concurrent reservations cannot exceed each global cap; shared local objects charge once; failed multi-property admission rolls back all partial leases; drain/reset/close release every reservation; all four busy workspaces stay within one envelope.
- [x] Add explicit handling for failed reservations in every holder path, including draft text replacement, formatted output, compare output, export snapshots, codec conversion, and file read. Keep the previous draft/view on a rejected user action.
- [x] Under global pressure, reclaim locally before dropping payloads. Cross-workspace reclaim is asynchronous and fair; protected holds remain intact. MQTT callback admission never waits for another state owner.
- [x] Add a shared two-job worker limiter. Cancellation of a queued or running job returns its slot and transient allocations.
- [x] Run focused ledger/budget/governor/ingress/overload/controller tests, including adversarial concurrent allocate/release and workspace shutdown.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*AppResourceBudgetTest*' --tests '*WorkspacePressureCoordinatorTest*' --tests '*PayloadLedgerTest*' --tests '*MemoryGovernorTest*' --tests '*IngressQueueTest*' --tests '*OverloadOutcomesTest*' --tests '*PublisherControllerTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Enabling multiple runtimes cannot multiply the previous storage/queue/topology limits silently.

### Task 15: Add workspace tabs and client-ID collision checks

**Files:** Create `src/main/kotlin/app/mqttdiscover/ui/workspace/WorkspaceTabs.kt`, `src/main/kotlin/app/mqttdiscover/workspace/ClientIdentityReservations.kt`, and `ClientIdConflict.kt` in the workspace model package. Modify `App.kt`, `ConnectionBar.kt`, profile picker, status strip, and process diagnostics.

**Interfaces:** UI reads WorkspaceRegistry and renders one selected WorkspaceRuntime with stable `key(workspace.id)`. `ClientIdentityReservations.tryAcquire(workspaceId: WorkspaceId, key: BrokerClientKey): IdentityLease?` atomically reserves conservatively normalized endpoint plus client ID; IdentityLease.close() releases once. `ClientIdConflict.describe(key, owner): String` produces actionable UI copy from the reservation owner. Hold the lease across Connecting, SecretRequired, Connected and automatic recovery; release on explicit disconnect/close or terminal failure without recovery. Repeated Connect in the same workspace replaces its attempt without briefly releasing a still-used identity.

- [x] **Step 1: Write the failing behavioral tests**, including `simultaneousConnectAndRecoveryShareAtomicIdentityReservations` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(1, successfulConcurrentAcquires); assertNull(secondAcquireWhileRecovering); assertTrue(acquireAfterExplicitDisconnect != null)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*WorkspaceTabsUiTest*' --tests '*ClientIdentityReservationsTest*' --tests '*ConnectionBarUiTest*' --tests '*StatusStripUiTest*' --tests '*DiagnosticsReportTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** UI tests: independent draft/query/view/selection; inactive tab still receives; tab state does not reset due to equal local generations; opening a profile focuses its workspace; close-cancel keeps the connection; clear/disconnect affects only the selected tab.
- [x] Closing a disconnected workspace with a dirty draft also offers the explicit discard decision; cancelling retains the draft and tab.
- [x] Collision tests include two Connects started simultaneously, recovery versus another workspace's Connect, password prompts, release on terminal failure, hostname case, and numeric IPv6 spelling normalization. BrokerClientKey uses normalized host, port, and case-sensitive client ID; exclude username/transport path so different credentials or WebSocket paths cannot bypass a collision on the same endpoint. Do not resolve DNS automatically or claim to detect aliases/load-balancer mappings. If aliases still cause a broker takeover, show it as that workspace's connection loss.
- [x] Keep the existing environment/banner visible beside Send and in destructive actions. Show tab state without fully composing inactive trees. Move one process-memory sampler/frame recorder to application scope and label totals versus selected-workspace counters.
- [x] Run workspace UI, connection bar, status, publisher, and diagnostics tests.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*WorkspaceTabsUiTest*' --tests '*ClientIdentityReservationsTest*' --tests '*ConnectionBarUiTest*' --tests '*StatusStripUiTest*' --tests '*DiagnosticsReportTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Two or more brokers can remain connected while the user changes tabs, with clear destinations and independent controls.

### Task 16: Prove asynchronous action isolation across workspaces

**Files:** Extend existing isolation, publisher, retained-clear, export, compare, payload-job, file, and profile-session tests. Add `src/test/kotlin/app/mqttdiscover/workspace/WorkspaceIsolationIT.kt`.

**Interfaces:** Consume WorkspaceIntent from Task 2 at action creation. Resolve only that registry entry and captured connection when completing it; never resolve the currently selected tab as a fallback. This task verifies the contract already used by Tasks 3–15 rather than introducing identity checks after features depend on them.

- [x] **Step 1: Write the failing behavioral tests**, including `lateCompletionTargetsCapturedWorkspaceAfterTabSelectionChanges` and the other cases listed below. In the named test, arrange the conditions described by its name and assert the resulting values; illustrative Kotlin assertions are:

```kotlin
assertEquals(bBefore, bAfter); assertEquals(aId, completedOperationWorkspaceId); assertEquals(0L, closedWorkspaceReservations)
```

- [x] **Step 2: Run the focused checks before implementation:** `./gradlew test --tests '*WorkspaceIntentTest*' --tests '*PublisherControllerTest*' --tests '*ExportControllerTest*' --tests '*CompareJobsTest*' --tests '*PayloadJobsTest*' --tests '*PayloadFilesTest*' --tests '*RetainedClearServiceTest*'`. Expect the new test to fail because its feature/contract is absent; a compile failure is acceptable only for a newly introduced type. Investigate unrelated setup failures before continuing.

- [x] **Step 3: Implement the interfaces above and these behaviors.**

- [x] **Implement/verify:** Start a publish/retained-clear batch/export/compare/file load in A, select B, complete A's operation: B's draft, tree, result messages, and network calls remain unchanged.
- [x] Close A while each operation is queued/running; late completion is discarded or reported under A's captured operation, with all holds/temporary files released. Export cancellation leaves no partial destination.
- [x] Same broker/topic in A and B, equal receive IDs, simultaneous reconnect, refused unsubscribe, and secret prompt cancellation: verify identities and destinations remain isolated.
- [x] Opening B must not run the old profile-switch reset path against A. Preserve existing stale-connection and no-reroute regression tests.
- [x] Run the complete unit/UI suite and `./gradlew integrationTest --tests '*WorkspaceIsolationIT*' --tests '*IsolationIT*'`.

- [x] **Step 4: Rerun the same focused command:** `./gradlew test --tests '*WorkspaceIntentTest*' --tests '*PublisherControllerTest*' --tests '*ExportControllerTest*' --tests '*CompareJobsTest*' --tests '*PayloadJobsTest*' --tests '*PayloadFilesTest*' --tests '*RetainedClearServiceTest*'`. Require BUILD SUCCESSFUL, nonzero executed test counts, and zero failures/errors in fresh XML reports. Run the task-specific broker/load checks below as applicable; do not infer integration coverage from the regular test task.

- [x] **Step 5: Verify and commit the task.** Run the repository-required `./gradlew check`, preserve failure output, and make one conventional commit containing this task's source/tests/documentation only. Do not commit unrelated work or push/merge as part of this plan.

**Exit:** Every operation remains attached to its original workspace and connection contract through focus changes, reconnect, and closure.

### Task 17: Measure combined load, large payloads, and teardown

**Files:** Extend `src/loadtest/kotlin/app/mqttdiscover/load/Scenarios.kt`, `ScenarioRunner.kt`, and `ViewerScrollProbe.kt`; add a `loadWorkspaces` Gradle task in `build.gradle.kts`. Add new results to `docs/evidence/` without rewriting previous measurements.

**Interfaces:** The new scenario drives the workspace registry using isolated configuration/state directories and records per-workspace plus aggregate counters in one run directory.

- [ ] Rerun the existing single-workspace `loadNormal`, `loadBurst`, `loadLarge`, cardinality scenario, and `viewerProbe`; compare to their recorded baseline.
- [ ] Measure four workspaces: one retained burst at at least 2,000 messages/s while three receive normal traffic; switch selected workspace during the run. Separately test four concurrent normal workloads. Record hardware, payload distribution, duration, and topic counts.
- [ ] Separately load one 25 MB message in each workspace, pin some messages, keep drafts, scroll Hex/Base64 in the visible workspace, and run bounded exports/compare jobs. Do not combine 25 MB messages with a claimed unrestricted 2,000 messages/s rate.
- [ ] Require process RSS at or below 4,000,000,000 bytes for the supported scenarios and visible-workspace handoff/application within one second. Report losses explicitly. A saturated-capacity run can reject data visibly; it must not allocate without bound.
- [ ] Close/reopen workspaces for 100 cycles; assert registry/jobs/threads/leases return to baseline and inspect RSS trend for native leaks. Repeat measurements on Linux and Windows packaged apps.

**Exit:** Publish measured supported capacity and limits. If four workspaces fail a gate, fix the cause or propose an explicit revised boundary; do not quietly relax acceptance numbers.

### Task 18: Finish documentation and release gates

**Files:** Update `README.md`, the master plan/spec/mockup, guides under `site/src/content/docs/guides/`, and release/evidence documentation. Refresh generated OpenWiki content only through the repository's supported local workflow when implementation has actually changed source.

**Interfaces:** User documentation describes the shipped behaviors and measured limits from previous tasks, including saved profiles versus workspace connections versus broker sessions.

- [ ] Correct the stale README's planned diff/export statement and version/status against the actual release state.
- [ ] Document search scope, raw-byte formats/file actions, recent versus named messages, profile transfer, session-present limitations, Will behavior, and tab lifecycle.
- [ ] Run `./gradlew check`, confirm XML test counts and failures, then `./gradlew integrationTest`; record the new load-run directories and manual Linux/Windows results. Run the site's documented checks if its guides/build are affected.
- [ ] Verify existing QoS selectors, subscription multiplicity, TLS/mTLS/WebSocket, JSONL exports, history pinning/base comparison, and retained-clear behavior remain covered.
- [ ] Review the final change against this plan; leave incomplete manual/load gates open explicitly. Release tagging/pushing remains a separate authorized action.

**Exit:** All six selected feature groups meet their acceptance criteria, documentation matches code, and the remaining work is accurately recorded.

## 7. Dependency and completion checklist

Critical dependencies: Task 1 before product implementation; Task 2 before new workspace-owned controllers; Task 4 before Tasks 6–8 and 11; Tasks 9–11 before final profile-transfer format; Tasks 13–14 before enabling multiple-workspace UI; Tasks 15–16 before combined load validation.

- [ ] P1 topic search: Task 3.
- [ ] P1 reusable publishes: Tasks 7–8.
- [ ] P1 profile transfer: Task 12.
- [ ] P1 connection controls and Last Will: Tasks 9–11.
- [ ] P1 binary payload tools and raw files: Tasks 4–6.
- [ ] P2 simultaneous workspaces: Tasks 2 and 13–17.
- [ ] Regression and accurate docs: Task 18.
- [ ] Remaining P2 items retained in [the follow-up backlog](2026-12-05-mqtt-follow-up-backlog.md).

The plan deliberately specifies dependencies and completion evidence rather than calendar estimates. The workspace extraction, persistent-session reconciliation, and process-wide accounting carry the largest implementation uncertainty; their focused tests and measurements come before capacity or delivery-date promises.


## 8. Third check using Superpowers writing-plans

Reviewed December 5, 2026 using the skill's five-part self-review, after source-based planning and a separate read-only builder check. This records a review of the proposed plan; it is not an application test result or design approval.

| Check | Result and corrections |
| --- | --- |
| Scope/spec coverage | All five P1 groups and simultaneous workspaces map to tasks. Six remaining P2 groups and ten further candidates remain in the separate backlog. Split the product/architecture contract into a linked companion design. |
| Task/step clarity | Added explicit failing-test, implementation, passing-test and commit gates for each product task, named behavioral tests, representative assertions, concrete focused commands, and required fresh test counts. Documentation/load-only tasks keep their own suitable verification. |
| Interface and dependency consistency | Defined WorkspaceIntent in Task 2 before deferred controllers consume it; made raw-file replacement return Boolean with an explicit intent type; specified CONNACK context delivery with the connection; declared schema 3 descriptor fields before later tabs use them. |
| Review Focus | Every listed cross-cutting failure maps to tests. Added atomic broker/client identity leases across connecting, prompts and recovery; versioned secret-cache identity with independently owned live-attempt copies; invalid editor text must block sending old decoded bytes. |
| Proportion and handoff | Product choices live in the design; the plan concentrates on implementable tasks, files/interfaces and verification rather than implementation bodies. The output remains proposed, with no silent approval of new defaults or execution method. |

The structural check confirms all 18 tasks are numbered, all six selected groups have completion mappings, local document/source links resolve, and the repository has no tracked diff from this planning work. No product tests were run because no product code changed.
