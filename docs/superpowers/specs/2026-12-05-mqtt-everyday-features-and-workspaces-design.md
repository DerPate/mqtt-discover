# MQTT Everyday Features and Multiple Workspaces Proposed Design

> Proposed product and architecture contract for review. The companion implementation plan defines tasks and verification.

**Goal:** Add the five P1 feature groups identified in the repository audit and support independent, simultaneously connected workspaces; retain the remaining findings in a separate follow-up backlog.

**Architecture:** Extract the existing connection-and-inspection graph into a workspace-owned runtime while retaining shared application services. Deliver the P1 features against that boundary, then enable multiple workspace tabs with application-wide resource accounting. Keep the existing Kotlin, Compose Desktop, HiveMQ client, Jackson, and coroutine stack.

**Tech Stack:** Existing JDK 25, Kotlin, Compose Desktop, HiveMQ MQTT Client 1.4.1, Jackson, JUnit/Compose UI tests, and Testcontainers. No new runtime dependency is assumed.

**Spec basis:** The user's December 5 request selects all five P1 groups plus simultaneous workspaces. Existing behavior is grounded in the local checkout at commit `7dba95a`, version `0.1.1`. The November specification and decision log provide constraints; the proposed extensions below require their corresponding design/mockup updates before implementation.

**Status:** Implementation started on December 5, 2026. New settings and limits are branch targets. Acceptance and measured capacity remain open until the end-of-plan review.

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

## 3. Recommended design

### 3.1 Alternatives and selection

Three approaches are reasonable:

1. Add every P1 feature directly to the existing global graph, then redesign it for tabs. This produces the first UI changes quickly but requires moving every new controller and its state again.
2. Extract a workspace runtime without changing current behavior, build P1 features against it, then expose multiple runtimes as tabs. **Recommended:** it creates the ownership boundary once and allows incremental feature delivery.
3. Implement separate application windows/processes first. This provides independent connections but duplicates process overhead, complicates profile/template writes, and makes a shared 4 GB ceiling harder to manage.

This plan follows option 2 as a proposal. Detached windows, cross-workspace message comparison, and opening the same profile several times are outside this first version.

### 3.2 Saved profile, workspace, connection, and broker session

- A **profile** is persisted configuration, including subscription defaults.
- A **workspace** owns one runtime investigation: tree, counters, history, selection, draft, pending actions, and one profile association.
- A **connection attempt** is a particular transport/client instance owned by that workspace.
- A **broker session** is MQTT state held by the broker for a client ID. Its lifetime follows clean-start/session-expiry settings, independently of tab selection.

Use a stable `WorkspaceId` plus the existing local `Generation`, and a separate monotonically increasing attempt ID for individual connections. Do not compare a generation from workspace A with a generation from workspace B. Reconnecting to the same profile can preserve local history, as it does today; a result from a replaced connection attempt must still be rejected.

Workspace IDs are new UUIDs for each runtime lifetime and are never reused after close. Intent revisions are monotonic within that lifetime; clearing the workspace invalidates outstanding intents rather than resetting their revisions to zero.

### 3.3 Workspace behavior

Proposed first release behavior:

- Tabs represent workspaces. A tab shows the profile name, connection state, and a close action.
- Opening a profile creates a disconnected workspace; reopening an already open profile focuses its tab.
- Selecting a tab only changes the visible workspace. Other workspaces continue receiving.
- One workspace per saved profile in this release. For separate client identities, duplicate a profile and use distinct client IDs.
- Profile selection opens/focuses a workspace rather than replacing another workspace's connection.
- Disconnect preserves that workspace's local tree, history, and draft. Clear workspace affects only the selected workspace.
- Closing a connected workspace or one with a dirty draft first presents its concrete disconnect/discard consequence; cancelling leaves it intact. Closing cancels only that workspace's work and releases its resources.
- App shutdown disconnects all workspaces concurrently within a bounded application shutdown deadline. It does not publish their Wills deliberately.
- Restore tab/profile descriptors on restart, disconnected. Restore neither received history nor unsaved drafts. Do not enable automatic connection on restart as a side effect of this work.
- Profile edits apply to that profile's next explicit connection. Automatic recovery continues using the frozen connection configuration that originally established the session.
- Reserve broker/client identity atomically before an attempt starts, including Connecting, password prompts, Connected, and automatic-recovery states. Keep the reservation through recovery; release it after explicit disconnect/close or terminal failure with no recovery. Selecting a tab never releases it. A second workspace cannot take that identity while the first is recovering.
- Version the shared secret-cache key by authentication identity: profile ID plus endpoint, username, security/transport mode, and certificate/key/bundle references. Editing or importing changed authentication identity invalidates future-use cache entries. Each live attempt owns defensive copies of secrets for its frozen configuration and recovery; cache eviction must not zero those live copies. Zero the owned copies when their connection lifecycle finally ends. Never log the cache-key fields as a combined credential record.
- Deleting a profile requires closing its associated workspace first, avoiding orphaned active connections.
- Initial maximum: **four open workspaces**, subject to measurement before release. This is a proposed support boundary, not a capacity claim.

### 3.4 Topic search

Add a workspace-local topic search field above the tree. First version: case-insensitive literal matching over complete observed topic paths; no regex, payload search, or broker namespace discovery.

Search includes topics below collapsed branches. Display matching nodes with their ancestor context, temporarily expanding the filtered projection without modifying the user's normal expansion state. A matched structural branch does not automatically include every nonmatching descendant. Counts retain their original meaning; show a separate match count. Clearing the query restores normal expansion and selection. If selection is filtered out, keep the inspector's selection stable rather than switching it silently.

Update the filtered projection as topics arrive. Avoid rescanning every payload or rebuilding all row objects on every message. Traverse on the state owner, cache matches until the query or topic structure changes, and reject results from an obsolete query revision. If high-cardinality scanning exceeds the existing UI handoff budget, perform bounded scan chunks that yield on the owner thread; publish the new projection only when that query's scan completes.

### 3.5 Payload formats and files

Treat original bytes as authoritative. JSON/Text, Hex, and Base64 are explicit representations. Switching a representation must not publish, silently reinterpret bytes, or apply lossy UTF-8 conversion.

An editable draft can temporarily contain invalid text. Track that editor text and its validation revision separately from decoded bytes; disable Send until decoding succeeds for the current revision. Never send the last valid bytes while a newer invalid edit is visible.

- Hex accepts pairs of hexadecimal digits with ASCII whitespace between pairs; odd nibbles or invalid characters produce field errors.
- Base64 accepts the standard alphabet with valid padding and optional ASCII whitespace. Reject URL-safe characters and malformed padding in this first version.
- Codec-generated editor text is compact Hex or standard padded Base64, without inserted whitespace, so a converted maximum-size editable payload fits its own editor bounds.
- An empty value in any format represents zero bytes.
- Editing stays limited to **1,000,000 decoded bytes**. Allow representation-specific editor character limits: at most 2,000,000 compact Hex characters or 1,333,336 compact Base64 characters, plus at most 16,384 ASCII whitespace characters. Reject either bound before decoding. Count decoded bytes in the Send summary.
- For larger payloads, keep the existing Original-byte draft and view-only behavior. Load raw files up to **26,214,400 bytes**, matching the current maximum; send those original bytes unchanged.
- Add **Load payload from file** and **Save original payload**. These operate on raw bytes. Existing JSONL history export remains separate.
- File reading/writing and codec work run outside the UI thread, with cancellation and workspace/draft revision checks. Reading a file that grows beyond the cap fails without truncating or replacing the existing draft.
- Write through a temporary sibling and replace the destination only after success, following the exporter's all-or-nothing behavior.
- Render binary representations by visible rows using the existing painted-text approach. Hex rows cover 16 input bytes; Base64 rows cover 48 input bytes, yielding 64 output characters except the final padded row. Do not materialize a full Hex/Base64 string for a 25 MB payload.
- Existing text search remains available in text views. Binary-pattern searching is follow-up scope.

### 3.6 Recent sends and named messages

Provide two distinct tools:

**Recent sends:** workspace-local, session-only recall. Capture the immutable draft accepted by Send, including bytes, QoS, retain, properties, and display encoding. Blocked validation attempts are not added; accepted attempts can remain recallable even if the broker refuses them. Do not imply they were delivered. Proposed bounds: 50 entries per workspace, 200 across the application, and 16 MiB of retained content across the application. Older entries are evicted. Payloads above the edit limit retain outcome metadata but do not add another large recall payload; explain when content is unavailable.

**Named messages:** explicitly saved reusable messages associated with a profile, stored independently of the connection-profile file. Store topic, original payload bytes, representation, QoS, retain, and supported properties. Loading fills the draft and never sends. Payloads are limited to the edit limit; proposed library limit is 32 MiB of serialized data across all profiles, with a bounded file parser. Deletion or renaming is explicit. Automatically recording received traffic or persisting all recent sends is excluded.

Both flows replace a draft through a single controller operation, invalidate queued copies/loads, and require a discard decision when replacing a dirty draft. Never reuse a previous operation's destination connection when loading it into the current draft. Templates contain no passwords or certificate/key material; payload content is saved only by the explicit save action.

### 3.7 Connection settings, persistent sessions, and Last Will

Expand profile configuration, preserving current defaults for existing profiles:

| Setting | Default | Proposed valid values |
| --- | --- | --- |
| Keepalive | 30 seconds | 0–65,535 seconds; zero disables keepalive |
| Connection timeout | 10 seconds | 1–300 seconds; applied consistently to socket/MQTT/TLS/WebSocket connection stages |
| Automatic reconnect | Enabled | Enabled/disabled |
| Reconnect attempts | 10 | 1–100 when enabled |
| Reconnect initial/max delay | 1 / 30 seconds | 1–300 seconds each; maximum must be at least initial |
| MQTT 3.1.1 clean session | Enabled | Explicit boolean |
| MQTT 5 clean start | Enabled | Explicit boolean |
| MQTT 5 session expiry | 0 seconds | 0–4,294,967,295 seconds; distinguish zero from never-expire value |
| Last Will | Disabled | Topic, payload/encoding, QoS, retain; MQTT 5 properties and Will delay |

Separate the persisted connection defaults from attempt-time behavior. With MQTT 5 clean start enabled and nonzero expiry, explicit Connect starts fresh; automatic reconnect uses clean start false so it can resume the session just established. With clean start false, explicit Connect also requests resume. MQTT 3.1.1 clean session keeps its configured meaning on both paths.

Extend the adapter result to expose CONNACK session-present and any server-returned effective session/keepalive values that the pinned library exposes. This is necessary for truthful status and subscription reconciliation. The [HiveMQ connection documentation](https://hivemq.github.io/hivemq-mqtt-client/docs/mqtt-operations/connect/) documents clean start, expiry, keepalive, and Will configuration; verify exact API signatures against version 1.4.1 before implementing adapters.

Persistent-session subscription policy:

1. No previous broker session: apply the desired subscription list, as today.
2. Resumed session with known grants in this running workspace: preserve unchanged granted filters; apply additions/changes and known pending removals. Do not resend unchanged filters just because a transport was replaced.
3. Resumed session after application restart, where the complete broker subscription list is unknown: subscribe the current desired filters to establish their grants. Clearly distinguish desired local filters from the unknown complete broker session inventory; do not claim unknown filters were removed. Starting fresh is the explicit way to discard that broker session.
4. A refused unsubscribe must preserve the effective filter and its failure, retaining the existing D27 behavior.

This scope supports broker-retained subscriptions and offline incoming delivery. It does not add a durable outbound queue or promise to recover every outbound QoS exchange after recreating a library client. Keep truthful outcome-unknown reporting and no application-level automatic resend.

Will configuration reuses payload codecs and property validation. A normal Disconnect must suppress the Will; tests simulate abrupt transport loss separately. MQTT 5 Will delay is an unsigned 32-bit interval and interacts with session expiry. MQTT 3.1.1 must not silently drop MQTT 5 Will properties or delay: require those settings to be removed or explicitly reset when changing protocol. Will payload editing uses the same decoded edit limit.

### 3.8 Profile transfer and migration

Increment the internal profile schema from 2 to 3 once for the combined settings/workspace-descriptor change. Declare optional workspace-descriptor fields with empty defaults in the schema task, even before tabs are enabled. Read version 1 and version 2 documents with their current compatibility rules; new settings get the exact defaults above. Internal schema version and export-format version are separate; the new export envelope starts at formatVersion 1.

Export selected profiles to a versioned MQTT Discover JSON envelope containing only profile configuration. It includes the username, subscription defaults, and the new connection/Will settings. It excludes passwords/authentication secrets, runtime history, recent sends, named-message libraries, workspace runtime state, and certificate/key contents. Use explicit transfer records with Base64 for binary fields, rather than serializing runtime `Payload` implementations. Certificate references can remain paths, with a preview explaining that files must be available on the receiving machine.

Import parses a bounded file (proposed maximum 16 MiB and 100 profiles), rejects unsupported future schemas and duplicate IDs within the file, and produces a preview before any change. Export enforces the same bounds so every successful export is importable. Handle each conflict as **keep existing**, **replace existing**, or **import as copy**. Copies receive new IDs and unique names. Replacing an open profile updates saved configuration only; it never silently reconnects a workspace. Unselected existing profiles and window settings are preserved. Internal profile loading also rejects unsupported future internal schemas without overwriting the original file.

Validate the entire chosen result and write it atomically. Cancellation, malformed input, missing permissions, or save failure leaves the existing document unchanged. Missing local certificate paths are reported as readiness issues without preventing configuration transfer; connecting still requires resolving them. No import operation initiates a connection.

The preview carries the application profile-document revision. If another profile edit changes that revision before Apply, rebuild the preview against the current document and require updated conflict choices. One application-owned profile repository serializes writes; do not overwrite intervening profile or workspace-descriptor changes from a stale preview.

### 3.9 Application-wide resource ownership

Do not duplicate the current full budgets per workspace. Keep these current limits as process-wide envelopes: 512 MiB retained payload/property storage, 128 MiB queued ingress bytes, 200,000 queued envelopes, 100,000 retained history records, 100,000 exact topics, and 64 MiB estimated topic structure. Preserve per-message and editor limits. The **4,000,000,000-byte resident-memory target remains for the whole process**, including all workspaces and native rendering.

Introduce an application resource coordinator with thread-safe, nonblocking admission/reservation counters. Each workspace keeps its own ledger, governor, queue, index, and state-owner thread. On the first local hold of an object, reserve application bytes; on its last release, return them. Retaining an already-held object for comparison/export/draft must not double-charge it. Transfer from an ingress reservation to retained storage must have explicit accounting; temporary overlap is bounded, not invisible.

Workspace owners reclaim only their own unpinned history/latest payloads. A coordinator can request reclaim from another workspace by posting to that owner; it never mutates that owner's state or waits in an MQTT callback. If capacity is still unavailable, preserve the existing explicit loss/not-retained behavior. Use round-robin reclaim requests for fairness; pinned data and current drafts are not silently invalidated. If protected data prevents progress, report the pressure rather than promising every workspace a minimum history.

Recent-send content consumes the same retained-memory envelope and also has its smaller 16 MiB cap. Named-message payloads load on demand, with an application-wide 4 MiB cache charged to that envelope. Text editor buffers, decoded files, codec transitions, formatted views, and diff inputs/outputs need bounded transient reservations too: propose a separate application-wide 128 MiB transient envelope, counting conservative actual buffer/UTF-16 storage estimates rather than decoded bytes alone. Once a transient result becomes a retained object, transfer accounting explicitly and release its temporary reservation. Proposed shared heavy-work limit: two concurrent jobs across all workspaces; export/file I/O also use bounded buffers. Preserve one-view limits within each workspace. Tasks 4–12 use bounded single-workspace allocation hooks initially; Task 14 attaches them to this coordinator before multi-workspace exposure.

Sample process RSS and frame timing once per application. Show selected-workspace counters separately from application totals; never sum the same RSS sample four times. Inactive workspaces continue ingestion and tab-state updates, but do not compose hidden trees or repeatedly build full expanded-row snapshots. Selecting a tab requests a fresh full snapshot.

These are engineering constraints to validate, not proof of capacity. The four-workspace support boundary is accepted only after measurements.

## 4. Global constraints

- MQTT callbacks only offer to ingress; state mutations and snapshots remain on the workspace state owner.
- Bind every asynchronous operation to its workspace, intent revision, and where applicable generation/connection attempt. Tab selection is never its destination lookup.
- `Payload` stays immutable. No payload, password, key material, or MQTT property values in logs.
- Preserve verified TLS host/certificate checks and the existing explicit transport/security selection.
- Preserve the painted-row renderer, 1,000,000-byte edit limit, 26,214,400-byte message limit, and 250 ms default UI cadence with the existing maximum of 1,000 ms.
- Update the layout mockup and specification before introducing visible UI. Record new adopted decisions and supersessions; do not rewrite historical evidence.
- Specifically supersede the one-environment restriction and D7's forced clean-session policy for opt-in settings. Existing profiles keep old defaults.
- Run tests/probes with temporary configuration and state directories. Do not use the user's real profiles/logs or OS input automation.
- Use existing dependencies unless a measured limitation justifies a reviewed change. Do not upgrade HiveMQ merely to obtain an assumed API.

## 5. Cross-cutting acceptance risks

Five cross-cutting failures require explicit regression coverage in the companion plan:

1. A file dialog or deferred result completes after selecting/closing another workspace: it applies only to its captured live owner, or is discarded. Tasks 5, 6, 8, 12, 16.
2. Two workspaces have equal local generation/receive IDs or identical client IDs: local identifiers never cause cross-routing; an atomic identity reservation covers simultaneous Connects and recovery. Credential copies for a live attempt survive cache invalidation after profile replacement. Tasks 2, 9, 12, 15, 16.
3. Hex/Base64, malformed UTF-8, and empty payloads: conversion preserves bytes or rejects input atomically; it never substitutes replacement characters. Tasks 4–6.
4. Persistent sessions survive network loss and broker restart: session-present drives reconciliation; no automatic outbound replay or duplicated unchanged subscriptions is introduced. Tasks 9–11.
5. Multiple busy or pinned workspaces exhaust shared limits: accounting remains bounded; counters/notices identify loss; close/cancel returns every reservation. Tasks 14, 16, 17.
