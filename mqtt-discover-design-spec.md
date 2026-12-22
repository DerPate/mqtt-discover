# Kotlin MQTT Discover — Functional, Design and Technical Specification

Date: 2026-11-03  
Status: Consolidated specification for review  
Purpose: A focused internal desktop tool, maintained by one developer.

## 1. Intent

Inspect MQTT traffic across internal environments without the UI freezing during retained-message bursts or large-payload inspection. Quickly identify active topic branches, inspect a short history of changes, and copy incoming payloads into a publish editor.

This document distinguishes agreed requirements from proposed implementation decisions. Numerical budgets not agreed below must be chosen through measurement rather than treated as established capacity.

## 2. Agreed scope

- Kotlin/JVM, Compose Desktop, HiveMQ MQTT Client.
- Primary platforms: Linux and Windows, with equivalent core functionality.
- Payload support up to 25 MB, rarely reached in normal traffic. Large payloads are view-only; payload editing is limited to a configurable edit limit (default 1 MB).
- Total application memory ceiling: 4 GB, including JVM heap and native allocations.
- Saved environment profiles; one active environment at a time.
- Connections over TCP or WebSocket, secured with mTLS, TLS (server certificate verified), or unencrypted (D22).
- Editable subscription patterns.
- Expandable topic tree at every level, with subtree counters and direct-topic payload previews.
- JSON and plain-text payload inspection, including large messages.
- Short, bounded runtime history; oldest-message eviction is acceptable.
- Copy an incoming message to an editable publish form, including editable MQTT 5 application properties.
- Publish zero-byte payloads, including retained-message clearing on an exact topic.
- MQTT 5 is the preferred protocol and enables the specified publish properties; MQTT 3.1.1 is an acceptable fallback. A first usable MQTT 3.1.1 build is acceptable, with MQTT 5 publisher properties remaining planned scope.
- UI and MQTT reception must execute separately. Message-related work must not block the UI.
- Pending display updates must be handed to the UI every one second or less while traffic arrives.
- Optional message comparison and export; these are follow-up features, not prerequisites for the first usable release.
- No message-history persistence across application restarts.

## 3. Workloads and acceptance envelope

| Scenario | Agreed workload | Meaning |
| --- | --- | --- |
| Normal traffic | Approximately 250 distinct topics and 500 messages/s | Baseline validation workload |
| Retained-message arrival | At least 2,000 messages/s after connection/subscription | Required burst validation workload |
| Large payloads | Up to 25 MB, rarely reached | Receive, inspect, copy, and republish unmodified without UI blocking; payload editing only up to the configurable edit limit |

These workloads are validation targets, not hard-coded ceilings. Typical payload distribution, burst duration, topic cardinality during a burst, and test hardware remain to be recorded before performance sign-off. Proposed unit convention: 25 MB = 25,000,000 payload bytes; allocate and test headroom to 25 MiB to avoid a unit mismatch. The cap applies to payload bytes, not total encoded MQTT packet size; packet limits must allow topic and property overhead, subject to broker limits. Do not claim an unrestricted 2,000 messages/s guarantee independent of payload size.

## 4. Primary workflows

1. Select an environment profile, connect with its configured transport and security (mTLS, TLS, or none), and apply subscription filters.
2. Observe retained-message arrival without losing navigation responsiveness.
3. Collapse a large branch and watch subtree counts and last activity to check whether traffic is arriving.
4. Expand a branch, select an exact topic, and inspect its latest message or recent history.
5. Keep a selected historical message stable while newer messages arrive.
6. Copy a received message into the publisher, edit the topic or payload, and explicitly publish it.
7. Optionally compare two retained history entries or export selected runtime data.

## 5. UI behavior

### Environment profiles

Profiles persist connection configuration and subscription patterns. Proposed fields: name, broker host/port, client ID, protocol selection, transport (TCP, or WebSocket with a server path, default `/mqtt`), security mode (None, TLS, or mTLS), trust configuration (TLS and mTLS), client certificate/key references (mTLS only), and optional username settings if required by the environment. Support separate certificate/private-key files (proposed PEM input) and PFX/PKCS#12 identity bundles. MQTT 5 is preferred; MQTT 3.1.1 is an acceptable fallback. Select the protocol explicitly per profile; do not silently downgrade. MQTT 3.1.1 connections disable MQTT 5 property controls and clearly explain their unavailability.

Display the active environment and connection state prominently, including in the publisher. Switching environments disconnects the previous connection and starts a fresh runtime workspace. Proposed behavior: retain runtime data through a disconnect/reconnect to the same profile; clear it when switching profiles or using an explicit Clear action.

### Subscription management

Support adding, editing, and removing MQTT topic filters and selecting subscription QoS. Show pending, acknowledged, failed, and removed states. Editing a filter is an unsubscribe/subscribe operation, with partial failures shown explicitly. Apply the configured filters after reconnection. Prevent accidental duplicate identical filters in the editor.

Topic counts describe observed traffic, not the complete broker namespace. Overlapping subscriptions or protocol redelivery may result in repeated deliveries; counters measure received deliveries rather than unique business events.

### Topic tree

Use compact rows matching the provided reference: topic segment, topic/message counters, and a truncated inline payload preview. Expansion and collapse work at any depth.

**Exact-topic rule:** a row displays only the latest payload published directly on that exact topic. It never substitutes a descendant payload. A structural branch without a direct message has no payload preview. Collapsing a branch does not change this rule.

Proposed counter definitions:

- Topics: distinct observed descendant topic names with received messages; structural intermediate nodes do not count as additional published topics. Exclude the row's exact topic from its descendant count.
- Messages: received deliveries on the exact topic and all descendants since the runtime workspace started or was cleared.
- Last activity: latest local reception time on the exact topic or any descendant.

Counts and activity update while collapsed. History eviction does not decrease cumulative message counters. Topic counts do not imply broker-side existence or deletion. If topology must be pruned for memory, show that the visible topic inventory is incomplete and reset the affected inventory counts consistently.

Only visible expanded rows are rendered. Do not eagerly compose the complete tree. Preview text is length-bounded and prepared in background processing. Selection opens full message details independently of tree refreshes.

**Multi-select and context menu (D28).** Ctrl-click adds or removes a row, Shift-click selects the visible range from the anchor, and Escape reduces the selection to the anchor; Inspect always shows the anchor, the most recently clicked row. Right-click on an unselected row selects it alone first, then opens a menu with **Clear retained…** and **Copy latest message**. Both act on a scope: the selected exact topics plus every topic below a selected node that has a message in the local index, without duplicates, in tree order. Structural nodes contribute only their descendants. The scope is computed once on the state-owner thread when the action is chosen and does not change afterwards. **Copy latest message** puts `## <topic>` and the latest payload (decoded as UTF-8, at any size) on the clipboard for each topic in scope; a payload not kept for memory reads `<payload not retained (memory limit)>`, a non-UTF-8 payload `<binary payload, N bytes, not copied>`, and the text is capped at 64 MB with "Copied N of M topics; the clipboard limit is 64 MB.".

### Message details and history

Show exact topic, local reception timestamp, payload size, QoS, the received retain flag, and available MQTT 5 PUBLISH properties. Preserve supported application properties in runtime records for copy-to-publisher; include their memory in resource accounting. Treat that flag as protocol metadata rather than inferring device health or absolute message age.

JSON offers raw and formatted views; plain text offers a raw view. Invalid JSON remains readable as text with a non-blocking parse indication. Preserve original payload bytes independently of formatted output. Unsupported or malformed text is reported without crashing; binary decoding features are outside scope.

History is session-only and globally bounded by both bytes and message count. Show the current retained history, evictions, and oldest available timestamp. Per-topic history references shared message records rather than copying payloads.

Selecting a history entry pins a stable snapshot while it is inspected. Pinned messages, publisher drafts, latest-topic values, formatted representations, and diff results must also be included in memory accounting; history limits alone do not bound application memory.

Large messages use a read-only virtualized viewer in Compose; no JavaFX or Swing text component is required. A background worker scans the payload bytes once and builds a row-offset index (`IntArray`). Rows wrap at the number of characters that fit in the pane (D50; at least 140 in a window wider than 1080 dp, at least 40 in a smaller one), on UTF-8 code-point boundaries, because minified JSON may be a single multi-megabyte line; with a monospace font, wrap points are computed by counting rather than text measurement. A `LazyColumn` with a vertical scrollbar decodes only the byte slices of visible rows, and offers go-to-offset/line. Formatted JSON is produced by a streaming parser/generator (no object tree) into a bounded buffer and indexed the same way. Syntax highlighting applies only to visible rows. Search scans bytes in a cancellable worker and jumps to the matching row. Cross-row text selection is not required; copying uses explicit actions: Copy all (from original bytes), Copy row/value, and Copy to publisher. Parsing, formatting, searching, and diff generation run in cancellable background jobs. Changing selection cancels obsolete work, and a stale result cannot overwrite the new selection. Above a configurable formatting budget, retain raw inspection and explain why formatting is unavailable.

### Publisher

The publisher contains a destination topic, payload editor, QoS selector, retain toggle, and a collapsible MQTT 5 properties section. Show the active environment and encoded payload byte count next to the send controls. MQTT 5 is preferred for the complete publisher. On MQTT 3.1.1, topic, payload, QoS, retain, and retained clearing remain usable; MQTT 5 property controls are unavailable. These are PUBLISH properties, not an arbitrary HTTP-style header map.

#### MQTT 5 properties

| Property | Editor behavior |
| --- | --- |
| User Properties | Ordered, repeatable UTF-8 name/value rows; add, edit, remove; preserve duplicate names and ordering |
| Content Type | Optional UTF-8 string, for example application/json or text/plain |
| Payload Format Indicator | Explicit choice of omitted, unspecified (0), or UTF-8 (1); do not conflate omitted and zero |
| Message Expiry Interval | Optional unsigned 32-bit seconds; distinguish omitted (no expiry) from zero (immediate expiry) |
| Response Topic | Optional valid MQTT topic name without wildcards |
| Correlation Data | Optional bytes, edited as UTF-8 text or Base64 with explicit encoding; preserve copied bytes exactly |

Correlation Data is binary protocol metadata; supporting it does not add binary payload codecs to scope. Topic aliases, packet identifiers, DUP state, and subscription identifiers are transport/server metadata, not editable application headers to copy into an outgoing publish. Leave topic-alias management to the MQTT library.

Validate topic names, MQTT UTF-8 constraints, property byte lengths, numeric ranges, correlation encoding, and the broker's advertised packet/QoS/retain capabilities before dispatch where known. Do not silently discard properties if the active protocol cannot send them. Serialization and size validation execute outside the UI thread. Show actionable field errors and MQTT 5 broker reason codes on failure.

#### Copy from incoming

Copy the exact topic, original payload bytes, source QoS, and supported application properties into an independent editable draft. Preserve duplicate User Properties and Correlation Data bytes. Incoming updates never mutate that draft. Proposed default: retain is off, even when the source message has a received retain flag. Copying is never itself a publish action.

Payloads above the configurable edit limit (default 1 MB) are not editable. The draft references the original bytes and shows them in the read-only large-message viewer with the byte count; topic, QoS, retain, and MQTT 5 properties remain editable, and Send publishes the payload byte-for-byte unmodified. Optional follow-up: replace the payload from a file.

For Message Expiry Interval, display that a received value may already be reduced by the broker. Copying uses that displayed value as the new outgoing interval, not a claim to recover the original publisher's expiry or preserve its original deadline. Let the user edit or remove it.

#### Empty payloads and retained-message clearing

An empty payload is valid and encodes to exactly zero bytes: no whitespace, newline, JSON quotes, null literal, or byte-order mark is inserted. Empty input bypasses JSON syntax validation; non-empty invalid JSON remains publishable as explicitly selected plain text. Show `0 bytes` in the draft summary.

- Empty payload with retain off publishes an ordinary empty message and does not clear an existing retained value.
- Empty payload with retain on clears the broker's retained message for the exact destination topic. It does not delete a topic namespace, descendants, or local history, and it may be delivered to current matching subscribers.
- Wildcards are not permitted in publish destinations.
- Bulk clearing (D28): **Clear retained…** in the tree context menu sends one zero-byte, retained, QoS 1 publish without properties to every topic in the scope above, after one modal confirmation that names the environment and the topic count, warns "Includes M topics below the selected nodes.", lists the first 10 topics and notes that only topics shown in the tree are cleared. Scope, environment, connection generation and connection instance are captured together; if any changes before or during the batch, nothing more is sent and the rest counts as "not sent". The batch keeps at most 8 publishes outstanding, separate from the publisher, runs one at a time, and is enabled only while connected. The status strip shows "Clearing retained: X of N…" with **Stop**, then a result such as "Sent empty retained messages to 398 topics on <environment>; 2 refused (Not authorized)" that stays until dismissed and offers **Retry the rest** (refused, outcome unknown and not sent topics, through the same confirmation, same environment only). Retained messages on topics this client never received are not affected.

Proposed convenience action: **Clear retained message** on an exact topic prepares a draft with that topic, zero-byte payload, retain on, QoS 1 by default, and no optional properties. It bypasses ordinary non-empty JSON requirements and any copied expiry value. The user reviews the environment/topic summary and explicitly sends; preparing the draft sends nothing. Manual zero-byte publishing remains available through the normal form. No extra modal confirmation is required for this single-topic draft; the bulk clear above has one.

#### Dispatch and feedback

Capture an immutable draft and connection generation at Send. Never reroute a pending draft into a newly selected environment. Show asynchronous progress, failure, and broker acknowledgment/reason information appropriate to QoS; do not present acknowledgment as proof that an application consumed the message. QoS 0 can report transport submission, not verified retained clearing. Retained-clear feedback describes the publish result rather than claiming an independent broker-state check. No automatic application-level republish on reconnect; protocol-level QoS recovery remains the library's responsibility.

Protocol references: [HiveMQ MQTT Client publishing](https://hivemq.github.io/hivemq-mqtt-client/docs/mqtt-operations/publish/) and [HiveMQ retained-message behavior](https://www.hivemq.com/blog/mqtt-essentials-part-8-retained-messages/).

### Optional comparison and export

Diff: explicitly select two available messages. Initial proposal is text comparison, with optional JSON formatting before comparison; semantic JSON comparison is deferred. Bound CPU/output size and allow cancellation.

Export: explicit user action to a chosen destination, from a bounded snapshot of available records. Proposed format is JSON Lines with metadata and safely escaped text payloads. Export runs in the background and reports completion, failure, and any unavailable data. It does not enable automatic persistence.

## 6. Architecture and alternatives

### Chosen direction

A single desktop process with an asynchronous MQTT adapter, background-owned runtime state, and a bounded UI update bridge. This matches the agreed Kotlin/Compose/HiveMQ stack and one-environment scope. Use a small number of internal modules or packages rather than services.

Bounded memory history was selected over temporary disk-backed history. It is simpler to maintain and fits a short investigation window. Disk-backed recording would provide longer capture but adds indexing, I/O, cleanup, and retention behavior beyond the current need.

For UI delivery, coalesced state changes are proposed instead of one UI event per incoming message. Preserve individual history entries within the history budget, while showing the latest tree state per update interval.

### Components

| Component | Responsibility |
| --- | --- |
| Profile store | Persist non-message configuration and external credential references |
| MQTT adapter | Connect over TCP or WebSocket with none/TLS/mTLS, subscribe/unsubscribe, publish, and deliver immutable message envelopes |
| Runtime state processor | Own topic index, counters, latest values, and bounded history |
| UI update bridge | Coalesce dirty state and provide bounded immutable updates |
| Payload workers | Decode, format, search, diff, and export outside UI execution |
| Compose presentation | Render current state, manage interaction, and dispatch commands |

MQTT callbacks do minimal work: capture metadata, take safe ownership of payload bytes, and enqueue. Do not parse JSON, build previews, or wait for UI processing inside callbacks. Verify buffer ownership and callback execution semantics against the selected HiveMQ release during implementation.

Use one background owner for mutable runtime state initially. Parallelize expensive payload work separately. This is a proposed simplicity choice; benchmark before adding state-processing concurrency.

### One-second update requirement

Use a periodic flush independent of message arrivals, with a proposed default interval of 250 ms and a configurable maximum of 1,000 ms. Do not use an inactivity debounce, which would never flush during continuous traffic.

Swap or drain the dirty-state accumulator safely; newly arriving changes go into the next batch. Clear only state included in the handoff. Keep at most one pending UI update and coalesce newer state into it. Updates carry a revision/generation so skipped batches cannot lose changes or apply data from a previous environment. A full resynchronization is available when incremental continuity is lost.

Under both normal and retained-burst validation workloads, the acceptance criterion is no more than one second from MQTT callback receipt to UI handoff and visible application of counters/latest state. Measure callback-to-processing, processing-to-handoff, and handoff-to-display delays separately so an ingress backlog cannot hide stale display state. This is a measured responsiveness requirement, not a hard real-time JVM guarantee. UI work per update must be bounded; handing off a giant batch is insufficient.

### Capacity and overload

Bound ingress queues by bytes and count, background work concurrency, history, latest-value storage, topology, previews, and pending UI state. Avoid unbounded coroutine launches, one task per message, and duplicated full-payload strings.

Proposed overload behavior: remove the oldest queued envelopes to preserve recent traffic, count each removal, and show an explicit overload indicator. This is distinct from normal history eviction. Never label queue loss as history eviction or silently imply complete counts. After an ingress loss, counters represent processed deliveries and are marked incomplete for that interval.

The configured single-payload budget must permit the agreed 25 MB maximum. For a single payload exceeding the supported size or a runtime allocation that cannot fit within the total memory budget, record topic/metadata and an explicit payload-not-retained marker. Do not silently truncate the original and later publish it as a complete message. Latest payloads must have their own bounded allocation strategy; preserve tree metadata if payloads are evicted and indicate preview unavailability.

Topology limits must be configurable, visible, and comfortably above measured workloads. They are resource safeguards, not a 250-topic product ceiling. A topic-inventory reset/prune policy must be chosen and tested before implementation is considered complete.

### Four-gigabyte memory envelope

Treat 4 GB as the total application process budget, not a 4 GB Java heap setting. Account for heap, direct/network buffers, TLS, thread stacks, Compose rendering/native resources, and transient copies. Proposed initial tuning is a maximum 2 GiB heap with at least the remaining envelope reserved for native use and operating headroom; verify actual process memory on Linux and Windows and adjust before release. The application target is at most 4,000,000,000 resident bytes during agreed validation runs, not merely an internal retained-payload counter.

Use shared immutable payload records across history, latest-topic state, and an unmodified publish draft. Limit simultaneously decoded/formatted large-message views and avoid constructing a full JSON object graph solely to show a 25 MB message. Raw viewing up to the supported maximum must remain available even when pretty formatting or optional diff is declined for resource reasons. Payload editing is limited to the configurable edit limit (default 1 MB), so editor buffers and undo storage stay small; larger payloads are republished from their original bytes. An unedited copied payload preserves original bytes; edited text is encoded as UTF-8, with encoding and byte count shown explicitly. Large-message support and the 2,000 messages/s burst are separate validation dimensions; a stream of 25 MB messages at that rate is not an agreed requirement.

Proposed starting payload budget: 512 MiB shared across history/latest/pinned/draft payload storage, 128 MiB ingress queue, and separately bounded preview/format caches. These are tunable starting points, not user-mandated allocations. Count a shared payload once; account for editor/decoded/serialization copies separately. Use pressure-driven eviction of unpinned history before declining a new payload. A rare 25 MB payload must fit under normal validation conditions.

## 7. Connection security and lifecycle

Each profile selects a transport (TCP, or WebSocket with a server path) and a security mode independently (D22). **None** connects unencrypted and loads no TLS material. **TLS** validates the broker's certificate and hostname without a client certificate. **mTLS** additionally presents a client identity, as described below. TLS and mTLS never fall back to an unencrypted connection, and WebSocket never falls back to TCP; certificate and hostname verification cannot be turned off. Default ports follow the choice (TCP 1883 / 8883, WebSocket 8080 / 8443) unless the user entered another port. For mTLS: validate broker trust and hostname; load client identity through JVM TLS configuration. Accept separate client certificate/chain and private-key files, or a PFX/PKCS#12 bundle. Provide a CA/trust input independently of the client identity. For bundles with multiple identities, allow alias selection. Support password-protected PFX; prompt for its password per run. Proposed PEM baseline: X.509 certificates/chains and unencrypted PKCS#8 keys; additional private-key encodings and encrypted PEM support remain explicit compatibility decisions based on sample internal certificates. Do not require users to convert PFX manually. Keep private keys external to profile documents. Proposed initial policy: store certificate/key paths, prompt for required secrets per run, and do not persist passwords in plaintext. Report missing files, invalid identity, trust failure, hostname mismatch, and connection errors clearly. When a WebSocket handshake gets a plain HTTP answer (for example another service on that port, or a wrong path), name the status: "The server at <host>:<port> answered HTTP <status> instead of opening a WebSocket. Check the port and path." (D23).

Connect, certificate loading, disconnect, and reconnect execute off the UI thread. Bound reconnection retries with backoff and expose cancellation. On profile switch, cancel previous jobs and ignore late callbacks using a connection generation identifier. Shutdown cancels workers and releases runtime messages; no automatic message export occurs.

## 8. Non-goals

No binary codecs, schema registry, plugin system, scripting, automatic replay, broker administration, durable capture, cloud synchronization, collaboration, or simultaneous environment connections in the initial scope. No requirement to discover topics to which the client has not subscribed.

## 9. Verification and delivery slices

1. Profiles, mTLS (TLS, unencrypted and WebSocket added by D22), connection lifecycle, editable subscriptions.
2. Topic state, compact virtualized tree, counters, and periodic background-to-UI updates.
3. Bounded history, large JSON/text inspection, and publisher copy/edit/send.
4. Performance verification, overload visibility, reconnect isolation, and separately built/tested Linux and Windows distributions. Bundle a compatible JVM runtime, except in Arch Linux packages, which depend on the system Java runtime per the Arch Java packaging guidelines; exact installer formats and supported OS versions remain packaging decisions.
5. Optional diff and explicit export after the core workflows are usable.

Acceptance checks:

- Sustain the normal workload and run a continuous 2,000 messages/s retained-burst simulation with recorded payload distribution and duration. Within this agreed benchmark envelope, process all deliveries accepted by the MQTT callback with zero ingress drops; bounded history eviction remains permitted.
- Navigate, expand/collapse, select messages, and edit a publish draft during ingestion; record UI latency and flush intervals.
- Continuous arrivals do not postpone flushes beyond one second under the validation workload.
- Deep collapsed branches keep correct aggregate counts; inline previews never use descendant payloads.
- Memory plateaus within the configured budgets during a soak test, including large payloads and increasing topic cardinality.
- History eviction, ingress loss, payload rejection, and topology pruning have distinct visible outcomes.
- Large-message formatting/diff cancellation does not affect reception or leave stale UI results.
- Environment switches cannot mix trees, history, callbacks, or publish destinations.
- TLS and mTLS failures are actionable; successful connection validates broker identity.
- Restart restores configured profiles but no message history.
- On both Linux and Windows, receive, inspect (raw and formatted), copy, and republish unmodified a 25 MB JSON and plain-text message without UI blocking, including a single-line minified JSON payload; verify payloads above the edit limit are read-only in the publisher; measure total process memory through burst and soak tests and remain within 4 GB.
- Exercise both separate key/certificate files and password-protected PFX, including certificate chains and invalid-password errors.
- MQTT 3.1.1 mode supports ordinary/empty publishing and retained clearing while disabling MQTT 5 controls; MQTT 5 mode exercises all specified properties.
- Round-trip MQTT 5 publish properties through a test subscriber, including duplicate User Property names, omitted versus zero expiry, and Correlation Data bytes.
- Copy-to-publisher preserves supported properties and original payload bytes while leaving retain off by default.
- Verify a zero-byte non-retained publish leaves a pre-existing retained value available to a fresh subscription.
- Verify a zero-byte retained publish removes a pre-existing retained value for that exact topic: a fresh isolated subscription receives no retained value, while a retained value on a child topic remains available. Use a controlled broker with no concurrent publisher for this check.
- Clearing does not delete runtime history, accepts 0 bytes without JSON padding, and reports denied publish/retain capability accurately.
- Profile switching during publish never sends the draft to the replacement environment.

## 10. Decisions still open

- Typical payload distribution and retained-burst duration/cardinality; maximum payload is 25 MB.
- Benchmark machines and supported Linux distributions/Windows versions; Linux and Windows are primary.
- Internal PEM key encodings/encryption requirements; separate key/certificate files and PFX are supported identity inputs.
- Protocol delivery order and session/reconnect settings; MQTT 5 is preferred, MQTT 3.1.1 acceptable.
- Final subdivision of the 4 GB total process-memory ceiling and topology pruning behavior, chosen from measurements.

These are explicit review items. They do not justify adding unrelated features. The technical sections below provide proposed defaults and acceptance evidence; this specification does not start implementation.


## 11. System overview

The application is a local desktop process. Its only required network dependency is the selected MQTT broker. Profiles and certificate references are local configuration; message records, tree state, and publisher drafts remain in memory. Files are written only for profiles/settings or an explicit export.

```mermaid
flowchart TD
    Broker["MQTT broker"]
    subgraph App["Desktop application — Linux / Windows"]
        Adapter["HiveMQ adapter (TCP/WebSocket, TLS/mTLS)"]
        State["Background state processor"]
        Bridge["Coalesced UI updates"]
        UI["Compose Desktop UI"]
        Workers["Bounded payload workers"]
        Profiles["Local profile store"]
    end
    Identity["Key and certificate / PFX"]
    Broker <-->|"MQTT over TCP or WebSocket, optionally TLS"| Adapter
    Identity --> Adapter
    UI -->|"Connection and publish commands"| Adapter
    Adapter -->|"Bounded ingress"| State
    State --> Bridge
    Bridge -->|"250 ms proposed; ≤ 1 s required"| UI
    UI -->|"Inspect / format / compare / export"| Workers
    State -->|"Immutable message references"| Workers
    Workers -->|"Generation-checked results"| UI
    Profiles --> UI
```

The arrows describe logical data flow, not permission to mutate UI state from a worker. Profile I/O, certificate loading, command preparation, and worker result preparation happen in background execution. The UI thread owns presentation state only.

## 12. Use-case overview

One actor, the internal engineer, performs all interactive operations. The broker participates in connections, subscriptions, and publication. The diagram groups related use cases to keep the scope readable; detailed flows follow below.

```mermaid
flowchart TD
    Engineer["Internal engineer"]
    subgraph Discover["MQTT Discover use cases"]
        Connect(["Manage profiles and connect (none, TLS, or mTLS)"])
        Observe(["Change subscriptions and monitor topic tree"])
        Inspect(["Inspect latest message and runtime history"])
        Publish(["Compose, copy and publish messages"])
        Clear(["Clear one retained message"])
        Optional(["Compare or export — optional"])
    end
    Engineer --> Connect
    Engineer --> Observe
    Engineer --> Inspect
    Engineer --> Publish
    Publish -.->|"Specialized zero-byte publish"| Clear
    Inspect -.-> Optional
```

| ID | Use case and precondition | Main flow | Result and failure behavior |
| --- | --- | --- | --- |
| UC-01 | Connect; valid profile selected | Load TLS material if the profile uses TLS, validate trust, connect, apply filters | Connected/subscribed state or actionable TLS/auth/subscription errors; individual filter failures remain visible |
| UC-02 | Change subscriptions; connection active | Validate filter, submit change, process acknowledgment | Configured and effective filter states shown separately; a failed change does not pretend to be active |
| UC-03 | Observe traffic; subscription active | Receive, update counters/history, hand off coalesced display state | Visible and collapsed rows stay current; overload is explicit |
| UC-04 | Inspect history; retained record available | Select topic/record, pin snapshot, load raw/formatted pages | Stable view despite new arrivals; expired/unavailable entries reported instead of silently selecting another |
| UC-05 | Publish; active profile connected | Create or copy draft, edit payload/properties, validate, Send | Immutable operation bound to connection generation; status reflects transport/broker result |
| UC-06 | Clear retained value; exact topic selected | Prepare zero-byte retained draft, review, Send | Single-topic retained clear; descendants and runtime history remain intact |
| UC-07 | Compare; two records available | Pin both records, choose comparison, run worker | Optional bounded diff; cancellation and resource-limit explanation |
| UC-08 | Export; records available | Choose bounded snapshot and destination, run worker | Optional explicit file; completion/failure shown without automatic recording |
| UC-09 | Bulk clear retained / copy latest; topics selected in the tree | Select, open context menu, confirm (clear) | Zero-byte retained publishes to the frozen scope with per-outcome counts and Retry the rest; or `## topic` / payload text on the clipboard |

## 13. Requirement catalog and traceability

The catalog supplements the behavioral detail above; it does not replace it. “Core” identifies the first usable application. MQTT 5 publishing completes the preferred protocol scope; comparison and export remain optional.

| ID | Requirement | Scope | Use cases | Verification |
| --- | --- | --- | --- | --- |
| FR-01 | Save/select environment profiles; one active connection | Core | UC-01 | Restart/profile-switch checks |
| FR-02 | TCP or WebSocket; none, TLS, or mTLS using separate key/cert or PFX; broker identity validation whenever TLS is used | Core | UC-01 | TLS integration fixtures on both OSs |
| FR-03 | Add/edit/remove subscription filters and QoS | Core | UC-02 | Broker acknowledgment and partial-failure checks |
| FR-04 | Expand/collapse all topic levels; aggregate counters/activity | Core | UC-03 | Deep/wide synthetic trees and broker burst |
| FR-05 | Inline preview only from exact row topic | Core | UC-03 | Parent-without-message and parent-plus-child fixtures |
| FR-06 | JSON/text inspection up to 25 MB | Core | UC-04 | Large-payload fixtures and UI interaction |
| FR-07 | Bounded session-only history with visible eviction | Core | UC-04 | Eviction, pinning, restart and soak checks |
| FR-08 | Copy/edit/publish original payload with QoS/retain | Core | UC-05 | Byte-preserving round trip and generation isolation |
| FR-09 | MQTT 5 application properties | Preferred complete scope | UC-05 | Property round trip, duplicate keys and encoding cases |
| FR-10 | Zero-byte publish and exact-topic retained clear | Core | UC-06 | Fresh-subscription retained-state checks |
| FR-11 | Compare two runtime records | Optional | UC-07 | Cancellation, output budgets and unavailable records |
| FR-12 | Explicit export | Optional | UC-08 | Snapshot consistency and write-failure checks |
| FR-13 | Multi-select tree actions: bulk retained clear and copy latest (D28) | Core | UC-09 | Scope, batch-outcome and connection-change tests; fresh-subscriber check against HiveMQ CE |
| NFR-01 | All message processing outside UI execution | Core | All | Execution instrumentation and interaction tests |
| NFR-02 | Display updates within 1 s under validation loads | Core | UC-03 | Callback-to-display timing |
| NFR-03 | 500 messages/s normal, 2,000 messages/s burst; zero ingress drops in envelope | Core | UC-03 | Reproducible workload report |
| NFR-04 | Total process memory at most 4 GB in validation | Core | All | OS memory sampling during soak/burst/large-message tests |
| NFR-05 | Linux/Windows functionality parity | Core | All | Native builds and platform smoke tests |

## 14. Interaction and visual design

### Workspace structure

| Region | Contents and behavior |
| --- | --- |
| Top connection bar | Profile, active environment (`host:port`, or `ws://`/`wss://host:port/path` for WebSocket), protocol, security chip (`mTLS · file`, `TLS · CA file` or `TLS · system trust`, `No TLS`), connection state, Connect/Disconnect. A connection without encryption to a host other than `localhost`, `127.x.x.x` or `::1` shows **Connected (unencrypted)** in amber instead of green |
| Subscription panel | Editable filters/QoS, configured versus acknowledged status; collapsible to recover space |
| Left pane | Resizable topic tree, compact rows, direct-topic previews, aggregate counts and last activity |
| Right pane | Selected exact topic, metadata, history list, raw/formatted payload view |
| Publisher tab | Independent draft, topic, payload, QoS/retain, MQTT 5 properties, byte count, explicit Send |
| Bottom status strip | Receive rate, processed count, queue pressure, history eviction, ingress loss, memory usage and display lag |

Navigation uses **Inspect** and **Publish** tabs in the right pane. Copy to publisher activates the Publish tab with a populated draft. Returning to Inspect preserves the draft. A selected history record does not auto-follow new arrivals; an explicit Latest selection restores live inspection. Selection and expansion are separate interactions.

Long topic segments and payload previews use ellipsis with full topic available through a selectable detail field. Use a monospace payload font, selectable text, keyboard navigation, visible focus, and resizable panes. Avoid flashing an entire tree per message; batch activity highlights and include timestamps/counts so status does not rely on color. Errors are shown near the affected control; connection-wide errors also appear in the status area.

### Agreed layout (2026-11-03)

The clickable mockup `mockup/layout-mockup.html` is the agreed reference for layout and interaction. It is not a pixel-perfect specification. Agreed decisions:

- Workspace: the regions above with **Inspect** and **Publish** tabs in the right pane; a draggable splitter between tree and right pane; subscription panel collapsible to a one-line summary.
- Visual direction: IDE-native dark theme (IntelliJ New UI style), neutral grays with one blue accent, Inter for UI text and JetBrains Mono for topics, payloads, and numbers. A single amber activity marker; errors red, success green.
- Topic tree rows: aligned columns — Topic (indented segment), Topics, Messages, Last (age such as `0.3s` or `4m`, not a clock time), and "Payload on this exact topic". Counts right-aligned in tabular figures; structural rows have no preview. Rows with children show a solid ▶/▼ triangle (muted colour, text colour on hover) in front of the segment; the indent and the triangle form one click target over the full row height, with a hover highlight and a hand cursor. The activity marker in the Last column fades after an update and is refreshed per periodic flush, never per message.
- Inspect: header with the selectable exact topic and the actions Copy topic, Copy to publisher, and Clear retained message…; an always-visible metadata grid (reception time, size, QoS, retain flag, MQTT 5 properties, User Properties in received order); below it a narrow history column to the left of the payload viewer. Selecting a history entry pins it with a banner showing newer-message count and Back to latest, the only way back to live messages; the button takes the banner's amber (outline and text) rather than the grey toolbar look, and the history column has no separate Follow latest control (D40).
- Changes (agreed 2026-11-28, D33): the payload view switch reads Raw · Formatted · Changes. Changes shows a unified diff (− removed rows tinted red, + added rows tinted green, three context lines, collapsed runs as “… N unchanged lines …”) of the shown message against the next older history entry, which the history list marks with a thin left bar; JSON is formatted before comparing. The toolbar reads “vs previous · HH:MM:SS → HH:MM:SS · N lines changed” and offers Copy diff instead of the find field and Copy all. A history entry’s secondary-click menu offers Compare with…, which makes it the base: a fixed “Base · pinned” slot above the history list shows its time and size, “no longer in history” once evicted, and Clear base; while set, the Changes view compares against it (“vs base”) and the pin banner reads “Comparing with base from HH:MM:SS”. Without a predecessor it says “No earlier message in history to compare with.”; for the base itself “This is the base.”; over a limit “Comparison isn’t available: {reason}.”
- Export (agreed 2026-11-28, D33): “Export…” in the Inspect header exports the selected topic; the tree’s context menu offers “Export messages…” for a single node without children and “Export subtree…” for a single node with children. The “Export history” dialog names the count and scope (“N messages of the topic … in history.” or “… of the subtree … and the topics below it in history.”), offers two modes as cards (“For scripts”: JSON Lines, one message per line, oldest first; “For sharing (Jira)”: a first header line naming app version, environment, subscriptions, time range and missing messages, never the client ID, username, passwords or key files; agreed 2026-12-12, D41: under the sharing card a format choice “Readable (Markdown)” (default) · “Technical (JSON Lines)”, disabled while “For scripts” is selected; Markdown writes a summary table with the same facts, then one section per message oldest first with JSON pretty-printed, binary payloads not shown and payloads over 10 KB shortened, and the suggested name ends in .md), shows the suggested file name and saves through the native save dialog with “Save to file…”. Progress and the result appear at the start of the status strip like the retained-clear batch (“Exporting … : N of M…” with Cancel; then the result with Show in folder and ×).
- Payload viewer: Raw/Formatted toggle, find, size/row summary, and Copy all. The large-payload viewer shows byte offsets in the gutter and an explanation when formatting is declined.
- Row width (D50, agreed 2026-12-22): Raw, Formatted and the publisher's read-only payload wrap at the pane width and rewrap shortly after a resize, in the background; the top line stays at the top, folds stay, and Find does not jump again. Rows are at least 140 characters in a window wider than 1080 dp and at least 40 in a smaller one. When a row is wider than the pane, a horizontal scrollbar appears; line numbers and fold triangles stay in place. Hex, Base64 and Changes keep their rows.
- Folding JSON (D49, agreed 2026-12-22): in **Formatted**, every non-empty object and array has a ▼/▶ triangle in its own column between line number and text; folded, it is one line with its size (`"axes": [ … 2 items ],`), and line numbers don't change. Shift+click includes everything inside. **Collapse all** next to Copy all keeps the top level visible and turns into **Expand all** once anything is folded. Folds stay for the next messages of the topic and are forgotten when another topic is selected. Find also counts matches in folded blocks and opens the blocks around the first one. Copy all copies the whole payload.
- Publish: environment banner at the top; topic, payload with JSON/Text format, QoS, retain with a live explanation of empty/retained behavior, collapsible MQTT 5 properties (replaced by an explanation on MQTT 3.1.1); a pinned bottom bar with byte count, QoS/retain, target environment, and Send; publish result shown above the bar.
- Profile setup: a single modal dialog opened from **Edit profiles…** in the connection bar; no wizard and no connection test. Profile list on the left (New, Duplicate, Delete, then Import… and Export…, in an even grid; the active profile is marked with a dot after its name, and long names and hosts end in an ellipsis; the active profile cannot be deleted) and the selected profile's settings on the right, in four tabs (D39): **General** (name, broker host/port, client ID, protocol, transport, username), **Security** (security mode, server trust, client identity), **Subscriptions**, and **Advanced** (connection settings and Last Will, whose fields appear once the Will is enabled). The dialog keeps a fixed height when switching tabs. The settings are: name, broker host/port, client ID, explicit protocol (MQTT 5 or MQTT 3.1.1, no fallback), transport (TCP or WebSocket; WebSocket shows a Path field, default `/mqtt`), security (None / TLS / mTLS, with a one-line explanation), server trust for TLS and mTLS (CA certificate file or OS trust store; broker identity always verified), client identity for mTLS only (PEM certificate/chain + private key, or PKCS#12/PFX bundle with identity alias selection), optional username, and saved subscription filters with QoS. Each file path shows an inline check result (type, chain length, expiry, key match, or an actionable error). Save validates required fields and duplicate filters, opens the tab holding the first invalid field and marks that tab with a red dot; changes to the active profile apply after reconnect. The footer states the configuration location and that no messages, passwords, or keys are stored.
- Secrets prompt: connecting with a password-protected PFX (or a username) shows a small password dialog once per application session; the secret is kept in memory only and an incorrect password is reported in the dialog.
- Overload markers (slice 4, provisional pending confirmation): at the topology limit the tree header reads "Topic limit reached: N deliveries to new topics are not shown." and new topics are not added (no pruning); after an ingress loss it reads "Counts incomplete since HH:MM:SS: N messages were dropped before processing." until Clear workspace or an environment switch.
- Structural topic capacity (D25, 2026-11-08): besides the exact-topic limit, new topic paths are admitted against a structural budget (default 64 MiB) estimated before any node is created. A topic that does not fit is untracked as a whole (no partial nodes) and the tree header reads "Topic capacity reached: N deliveries to new topics are not shown." No pruning.
- Property retention (D24, 2026-11-08): MQTT 5 properties count toward the shared message-storage budget. When a record's properties cannot be kept, its MQTT 5 properties cell reads "MQTT 5 properties were not retained because of the memory limit." and Copy to publisher is disabled for that record; values are never truncated.
- Editor limit (D26, 2026-11-08): an edit or paste that would make a Text payload exceed the edit limit is rejected as a whole; the previous text stays and the field shows "Payload editing is limited to 1,000,000 UTF-8 bytes."
- Subscription removal (D27, 2026-11-08): an edit unsubscribes the old filter first. When the broker refuses or the unsubscribe fails, the old filter stays in the strip as still effective with the failure reason (failed-row style) and the replacement is not subscribed; a refused remove keeps its row the same way.
- First start and tour (D45): while no profile is saved, the window below the connection bar shows **Welcome to MQTT Discover** with one line on what the app does and two choices: **Create a profile** (opens the profile dialog on a new profile) and **Take the tour** (eight stops on sample data, nothing connects to a broker), with **Import profiles…** below them. The tour dims the window and spotlights one region at a time: workspace tabs, connection bar, subscriptions, topic tree, tree columns (with the Columns ▾ menu open; D47), Inspect, Publish and status strip. Its card shows "Step N of 8", the region's name, two or three sentences, **Skip tour**, **Back** and **Next**; Esc skips and the arrow keys move. From the welcome card the tour runs on a temporary workspace with built-in sample topics and closes it at the end, returning to the welcome card; its last step offers **Create a profile** next to **Done**. **Take the tour** in About runs it on the current workspace. Nothing about the tour is stored.
- About (2026-11-05): an info button (ⓘ) at the right end of the connection bar opens a modal **About MQTT Discover** dialog: app name and a one-line description; Build (version, short commit with `-dirty` when built from uncommitted changes, and the commit date — not a build time, so builds stay reproducible); Runtime (Java version and vendor, operating system and architecture, HiveMQ MQTT Client version); Folders (configuration and log directory, each with **Open folder**); Third-party software (a short list of the main libraries and fonts with their licenses) and **All third-party licenses…**. Footer: **Copy** puts build, runtime and folders on the clipboard as plain text for bug reports (no profiles, passwords or keys), and **Close**.
- Third-party licenses: a second window opened from the About dialog lists every runtime dependency (`group:artifact`, version, license) read from the dependencies' Maven metadata at build time — the SPDX identifier, otherwise the license name as published, otherwise "Unknown" — plus the bundled fonts, with a filter by name or license and a count of shown entries.
- Tree multi-select (D28, 2026-11-12): selected rows share the selection highlight; a right-click menu at the pointer offers **Clear retained…** and **Copy latest message** with a hint line ("147 topics including those below"); the confirmation dialog has a destructive **Clear retained** button and a default **Cancel**, and disables the button with "The connection changed. Close and select again." when the connection changes while it is open. The status strip gets a batch segment at its left end, before the counters, with **Stop** while running and **Retry the rest** and × when finished.
- Status strip: receive rate, processed count, ingress queue, history count/bytes/oldest, evictions, ingress loss, process memory against the 4 GB ceiling, display lag, and the update interval.
- Release update hint (agreed 2026-12-12, D42): when a newer final release is available, the status strip shows a small button **Update available · vX.Y.Z** at its right end, just before the activity indicator and the update interval; a release marked security-related reads **Security update · vX.Y.Z** in amber (the warning color). Clicking it opens the downloads page in the system browser; it stays for the rest of the run. When no browser starts, a notice at the right end of the status strip (where short notices appear, covering the counters while it shows) reads "The downloads page could not be opened. Open it in your browser: <link>" and stays until dismissed with ×; the link can be clicked (tries the browser again) or selected and copied. It is the first thing to shorten (ellipsized) when the strip is narrow and never displaces the counters, notices or export/retained-clear results. The app reads the public `release.json` on a background thread at startup, at most once in 24 hours (only the last attempt time is stored, as `update-check.txt` in the config directory); preview releases, an unknown installed version and failed checks show nothing.
- Settings menu and themes (D48, agreed 2026-12-22): a gear button, **Settings**, left of ⓘ in the connection bar, also on first start. Its menu has a **Theme** group: Default dark (the colours described above, the default), Catppuccin Latte, Frappé, Macchiato and Mocha, with a tick on the current one. A pick recolours all windows at once and is kept for the whole app across restarts; the menu stays open until Esc or a click outside. Catppuccin themes use the official palette with blue as the accent; only Latte's warning text is darker than the palette's yellow, so it stays readable. The Windows title bar follows the theme.
- Compact layout (D44, agreed 2026-12-15): the layout must work from a 1366×768 laptop (≈1366×700 dp) down to a minimum window of 960×600 dp. Numbers, times, sizes and counts are shown whole or not at all, and whatever is hidden is named with a way back. Tree columns drop by pane width (preview, then Topics, then Messages; Topic and Last stay; "Hidden: …" under the search; row tooltip with the values), and the tree folds to a "Topics" rail. A narrow Inspect moves Clear retained, Export and Save original payload into **More ▾**, shows history as two-line entries and folds it to a "History · N" rail; a short window starts the metadata as one line with **Details ▾**. Status counters drop by rank behind **+N more** (popover with every counter); rate, ingress loss and any warning always stay, and the release update hint keeps its place and stays whole, ahead of the counters (changes D42). A notice keeps a readable width with its full text on hover, and when even warnings don't fit, the export or batch result moves into **+N more**. A narrow tree keeps the search field on its own line. Dialogs fit the screen. Details: [compact layout design](docs/superpowers/specs/2026-12-15-compact-layout-design.md).
- Tree columns (D47, agreed 2026-12-16): a grip on the right edge of the "Topic" header sets the Topic width (at least 100 dp; double-click returns to automatic) and the payload preview takes the rest. **Columns ▾** at the right end of the search line, or a right-click on the column header, switches Topics, Messages, Last and Payload preview on or off; Topic always stays. The menu shows the Topic width ("Topic width: 150 dp" with an **Automatic** button, or "Topic width: automatic · drag the line after Topic"). Payload, then Topics, then Messages are hidden when they don't fit next to the Topic column (its set width, or 170 dp when automatic; the preview needs 120 dp), replacing the fixed pane widths above. "Hidden: …" names switched-off columns with "(off)" and opens the menu when clicked. **Keep this layout after restart** in the same menu is off by default; when ticked, the columns and Topic width are saved with the profile, otherwise each start begins with all columns and automatic width. Details: [tree columns design](docs/superpowers/specs/2026-12-16-tree-columns-design.md).

The acceptance criterion remains that tree monitoring, stable inspection, and publishing remain usable during traffic bursts.

### Everyday tools and workspace tabs (December 2026 implementation target)

The [implementation design](docs/superpowers/specs/2026-12-05-mqtt-everyday-features-and-workspaces-design.md) specifies default settings, limits, and error handling. These controls describe the target for the feature branch. The November layout above records the released behavior.

| Where | Interaction |
| --- | --- |
| Workspace tabs | Open a saved profile to create a disconnected workspace or focus its existing tab. Switching tabs preserves both connections and each tab's selection, history, and draft. Closing a connected or edited workspace explains which connection or draft will be lost. Restart restores tab descriptors disconnected. |
| Topic tree | Search matches a literal substring of an observed path, including collapsed descendants. Show matching paths with their ancestors. Clearing the search restores the normal expansion state. |
| Inspect and Publish | Hex and Base64 represent the original bytes. Inspect can save the raw bytes of the shown record. Publish can load a file into the draft. Invalid edits disable Send. Existing Changes, MQTT properties, and size limits still apply. |
| Publish | Recent lists this workspace's send attempts with their outcomes. Saved lists named messages retained for the profile. Recalling a message replaces the draft after resolving unsaved changes. Sending requires a separate action. |
| Profile connection settings | Keepalive, connection timeout, reconnect policy, and clean session/start are explicit. MQTT 5 additionally offers expiry and Will properties. The Will is optional. Profile edits take effect on the next explicit connection. |
| Profile transfer | Export selected profiles. Preview import conflicts with Keep, Replace or Copy, show unavailable certificate paths, and apply the accepted changes in one save. Importing never initiates a broker connection. |

The profile chooser operates on saved settings. Workspace tabs own live connections. A persistent broker session belongs to the broker and client ID. The detailed interaction and acceptance cases for each are in the [workstream plan](docs/superpowers/plans/2026-12-05-mqtt-everyday-features-and-workspaces-plan.md).

Workstream acceptance scenarios and implementation order follow.

- [Find an observed topic](docs/superpowers/specs/2026-12-05-topic-search.md)
- [Inspect, edit and move original bytes](docs/superpowers/specs/2026-12-05-payload-tools.md)
- [Recall sends and save named messages](docs/superpowers/specs/2026-12-05-reusable-publishes.md)
- [Configure a connection, resume a session and set a Will](docs/superpowers/specs/2026-12-05-connection-settings.md)
- [Move selected profiles between installations](docs/superpowers/specs/2026-12-05-profile-transfer.md)
- [Work with two live brokers](docs/superpowers/specs/2026-12-05-simultaneous-workspaces.md)

## 15. Technical contracts and state ownership

### Proposed internal data model

| Model | Principal fields | Ownership/lifetime |
| --- | --- | --- |
| EnvironmentProfile | ID, name, endpoint, client ID, protocol, identity reference, trust reference, desired subscriptions | Versioned local configuration |
| IdentityReference | Separate certificate/key paths or PFX path/alias; no persisted password | Profile configuration; secrets session-only |
| SubscriptionState | Filter, requested/granted QoS, desired revision, operation status, broker error | Active workspace |
| MessageRecord | Monotonic ID, generation, exact topic, wall-clock and monotonic receive time, immutable payload reference, QoS, retain, MQTT 5 metadata | Shared bounded runtime storage |
| TopicNode | Full path, child index, direct-message reference, direct/subtree counts, descendant published-topic count, last activity, inventory completeness | State processor only |
| PublisherDraft | Revision, source/profile ID, topic, payload reference/editor buffer, QoS, retain, optional property fields | Independent bounded draft |
| PublishOperation | Operation ID, connection generation, immutable encoded request, status/reason | Bounded runtime operation list |
| UiRevision | Generation, revision, changed visible-node summaries, status counters | Immutable coalesced presentation update |

Use wide counters for cumulative deliveries. User Properties are a list of pairs, not a map. Absent fields remain distinct from explicit zero/empty values where MQTT semantics differ. Local reception time and payload-embedded timestamps are not interchangeable.

Topic parsing preserves MQTT topic names exactly, including leading/trailing separators and empty path levels. Never lowercase, trim, collapse slashes, or normalize Unicode. Separate filter matching from display hierarchy. Counters include all processed received deliveries, including duplicates, because generic business-event deduplication is not possible.

### Execution boundaries

| Execution context | Allowed work | Must not do |
| --- | --- | --- |
| MQTT callback | Timestamp, safe payload ownership, bounded enqueue, ingress accounting | Parse, format, render, block for UI |
| State owner | Topic/history mutation, budget accounting, aggregate counters, dirty tracking | Render or perform expensive full-payload formatting |
| Payload workers | Cancellable decode, page indexing, formatting, diff, serialization/export | Mutate tree or Compose state directly |
| UI thread | Input/focus/layout, visible-row rendering, small state application, command dispatch | MQTT calls that wait, file I/O, full-payload copying/parsing/diffing |

Proposed commands are Connect, Disconnect, SetSubscriptions, SelectMessage, LoadPayloadPage, PreparePublish, SendPublish, ClearWorkspace, and optional Compare/Export. Each asynchronous result carries the workspace generation and relevant selection/draft revision. Results from an obsolete generation/revision are discarded and their resources released.

### Receive algorithm

1. Enqueue an immutable envelope with a monotonically increasing local receive ID.
2. The state owner updates the exact topic and its ancestor aggregates in work proportional to topic depth, not the full tree size.
3. Admit payload/history into shared storage under the budgets; evict oldest unpinned history as needed. Removing a history reference does not free a payload still referenced by latest state or a draft.
4. Mark changed nodes/status dirty. Preserve individual history entries within capacity; coalesce display summaries.
5. On the periodic tick, create bounded presentation updates independently of message arrivals. Publish visible summaries and overall counters; collapsed descendants need no rendered rows.
6. Keep the display bridge bounded. When combining revisions, merge all outstanding dirty keys or regenerate visible state; never replace a partial delta and lose earlier unacknowledged changes.

View selection/expansion requests are serialized with state access so workers receive consistent snapshots rather than mutable collection references. A rare expensive topology or page-index job must not starve the update tick; chunk work or perform preparation in a worker and apply small results.

### Connection lifecycle

Proposed states: Disconnected, Connecting, Connected, Reconnecting, Disconnecting, Error. Connected does not imply every subscription succeeded. User Disconnect cancels retry. Reconnect re-establishes desired subscriptions while showing partial failures; session-present handling must avoid relying on stale configured state. A profile switch increments the generation before accepting replacement traffic.

At Send, verify the current connection matches the captured profile/generation. An already submitted publish may have reached the old broker even if a switch/disconnect follows; represent an interrupted/unknown outcome honestly. Never automatically resend it through another environment. Limit outstanding publish operations and surface backpressure without disabling reception.

## 16. Configuration, packaging, and diagnostics

Proposed persistence is one schema-versioned JSON profile/settings document in the OS application configuration location. Write atomically using a temporary file and replacement. A malformed document produces a recoverable configuration error rather than silently replacing profiles. Store certificate paths as selected; use native file dialogs and support spaces/non-ASCII paths. Secrets and message records are excluded from configuration and routine logs.

Profiles may store desired subscription patterns; histories, expanded topic inventory, received payloads, draft payloads, and diff results are not restored across starts. Window size and optional UI preferences may persist as non-message settings. Explicit exports are user-managed files and are not auto-loaded on startup.

Use a single Kotlin/JVM Gradle project initially, with package boundaries for profiles, MQTT, runtime, payloads, publisher, and presentation. Prefer internal interfaces over a plugin framework. Pin compatible Kotlin/Compose/HiveMQ/JDK versions during implementation; no unverified version numbers are mandated here. Build and test installers on their target OS with a bundled runtime; Arch Linux packages never bundle one and depend on the system Java runtime instead. Installer formats, supported OS versions, signing, and release distribution remain deployment choices.

Diagnostics use bounded rotating logs without payloads, private keys, passwords, or full property contents. Expose received/processed rates, ingress queue bytes/count, drops, history evictions, unavailable payloads, worker queue length, flush/display lag, and heap/process memory. Distinguish measured process usage from estimated internal allocations.

## 17. Verification protocol and release gates

The checks in section 9 define behavior; this section makes the performance evidence reproducible. The following test durations and payload distributions are proposed starting fixtures and may be replaced with measured internal traffic before final sign-off.

| Run | Proposed fixture | Pass gate |
| --- | --- | --- |
| Normal soak | 250 exact topics, 500 messages/s for 30 min; 1 KiB UTF-8 payloads | No ingress drops; memory ≤ 4 GB throughout with no sustained growth after warm-up and configured history/cache budgets fill; display staleness ≤ 1 s |
| Retained burst | Preload 20,000 exact retained topics; exercise the real HiveMQ receive path at ≥ 2,000 callback deliveries/s using broker-side pacing if needed; no client-side throttling before measurement | No ingress drops; accurate processed counters; usable tree and ≤ 1 s display staleness |
| Large message | Separate 25 MB text/JSON records, including single-line minified JSON; inspect, copy, send unmodified while baseline traffic continues | Full byte-preserving handling, no UI-thread payload work, memory within ceiling |
| Cardinality growth | Increase distinct topics beyond the baseline until configured resource safeguard activates | No crash/unbounded growth; explicit incomplete-inventory/overload behavior |
| Failure matrix | Bad TLS identity/trust, refused subscription, denied publish, broker loss, rapid profile switching | Actionable state/error; no cross-environment data or publication |

Record broker/client versions, OS, CPU/RAM, heap/native settings, payload sizes, QoS, topic distribution, subscriber options, arrival times, callback-to-display lag, drops, and peak process memory. Measure at the callback rather than trusting generator send rate. A retained-burst run below 2,000 callback deliveries/s does not pass the burst gate. Memory plateau allows GC/native fluctuations, but not sustained growth after warm-up and cache/history saturation; the 4 GB ceiling applies throughout. Automated interaction during load should cover tree expansion, scrolling, history selection, and publisher editing. A proposed interaction target is p95 response below 100 ms and no observed stalls above 250 ms on the benchmark machine; this is a tuning target pending hardware confirmation.

Unit tests cover exact topic parsing, counters, history accounting/refcounts, property validation, and generation/revision isolation. Integration tests use a local controlled broker for plain, TLS and mTLS over TCP and WebSocket, retained clearing, protocol modes, and property round trips. Platform smoke tests cover certificate selection, PFX passwords, clipboard/publish copy, configuration paths, and packaged launch on Linux and Windows. No performance claim is complete without the recorded workload and hardware.

## 18. Final scope and remaining decisions

The complete intended product includes MQTT 5 publishing; an initial MQTT 3.1.1-only build is a permitted delivery slice, not a claim that MQTT 5 properties work over MQTT 3.1.1. Diff and export are optional extensions. The system remains one desktop process, one active environment, and session-only message storage.

Remaining user/environment inputs are supported OS versions, sample key encodings, typical payload distribution, and benchmark hardware. Remaining engineering choices include resource-budget tuning, precise topology pruning, and session/retry details. These must be documented and verified before release; they do not block using this specification as a design baseline.
