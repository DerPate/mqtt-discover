---
type: subsystem
title: Publisher and outcomes
description: How the Publish tab builds, validates and sends one draft — the draft model and Copy from incoming, the 1,000,000-byte edit limit, broker capability checks, PublishService binding a send to the connection captured at send time, the outcome texts including how QoS 2 is reported, and why a draft can never cross environments.
tags: [publisher, publish, mqtt5, properties, outcomes, retained, generation]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:24:43.946Z
sources:
  - id: openwiki-source-1bd9d82ca9044e942171ad82
    resource: repo://docs/superpowers/plans/2026-11-03-mqtt-discover-master.md
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-36f8235d8622ef2b2b00c069
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/HiveMq5Connection.kt
  - id: openwiki-source-89f6758fa1e3f2f8a495213c
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/PublishOutcome.kt
  - id: openwiki-source-13d8ff4b9fadf346063521ed
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadCodec.kt
  - id: openwiki-source-584b1cdeb0214eaf6b5edec4
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/DraftFactory.kt
  - id: openwiki-source-a823c6b168633972d071c6e6
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/DraftValidator.kt
  - id: openwiki-source-b1c16d41688ac159da4d9282
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/EditorReservation.kt
  - id: openwiki-source-c5f9652319c0c3a634c31e9a
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PayloadFileChooser.kt
  - id: openwiki-source-a7759b130ba1789f94db594a
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublisherController.kt
  - id: openwiki-source-050185169d5ee6fe44d96753
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/Publishing.kt
  - id: openwiki-source-3c37ff5d200d1a99df12f6a6
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublishService.kt
  - id: openwiki-source-069c669d4c6aed88fd38d58a
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublishState.kt
  - id: openwiki-source-365c581e9bba47f17c54b893
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/SendResultLine.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-7f40a285702f48633a58c809
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/publish/PublishPane.kt
  - id: openwiki-source-5254ad75fee324c2f9370954
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/SwingPayloadFileChooser.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-389dd503b1b0bf2defc17801
    resource: repo://src/test/kotlin/app/mqttdiscover/publisher/PublishingTest.kt
  - id: openwiki-source-0bcca9aadb6aba9e1a56295e
    resource: repo://src/test/kotlin/app/mqttdiscover/ui/workspace/WorkspaceScreensTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:24:43.946Z" }
---

# Publisher and outcomes

## The Publishing module

Publishing in one workspace is one module, `publisher/Publishing.kt` (D53), built by `WorkspaceRuntime` as `publishing`. It owns the draft's `PublisherController`, the payload-file controller and the saved-messages controller, and presents them through a small interface:

- `state: StateFlow<PublishState>`: the draft, field errors, summary, whether Send is possible, result line, original bytes, edit limit, rejected edit, decoded size, conversion error, the pending payload-file question and which library dialog is open (`library: LibraryMode?`, Recent sends or Saved messages). The flow is updated without a dispatcher hop, so an edit is in the state before `edit` returns and the editor never reads a stale draft. The publish target is not part of the state: `App` computes it from the profile and connection state, hands it to `setTarget` for the controller and passes it straight to `PublishPane` for the environment banner, so the banner never shows a stale target for a frame.
- `PublishActions` (edit, switch encoding, send, load payload file, confirm or cancel the file replacement, open a library, save draft as) plus `closeLibrary`, `loadRecent`, `loadSaved`, `renameSaved`, `deleteSaved`, `submitName`, `cancelName`, `setTarget`, `copyFrom`, `prepareRetainedClear` and `saveOriginal`.
- `recentSends` (this workspace's recall entries as library rows), `savedMessages`, `namePrompt`, `isDirty`.
- `notices: Flow<String>`: a buffered channel (16, oldest dropped), so a notice raised while no one collects it, for example in a background tab, is delivered when the workspace's screen state starts collecting. Only one listener may collect them: a second collector fails at once with `IllegalStateException` instead of quietly taking some of the notices.

The Publish tab (`ui/publish/PublishPane.kt`) only renders `publishing.state` and calls `publishing`; `App` hosts the library dialogs from the same state. Native file dialogs come in through the `PayloadFileChooser` port (`chooseLoad`, `chooseSave`), which `Main` fills with `SwingPayloadFileChooser`; tests and load runs use `PayloadFileChooser.NONE`. The whole `publisher` package is free of `ui` imports (`LayeringTest`), and `PublishingTest` exercises the module without Compose.

## Draft model

Each workspace's Publish tab owns exactly one `PublisherDraft` (its `PublisherController`, inside the workspace's `Publishing`, D34, D53): revision, profile id, topic, payload, QoS, retain and `DraftProperties` (user properties as an ordered list of pairs, content type, payload format indicator *omitted / 0 / 1*, message expiry, response topic, correlation data as UTF-8 or Base64).

The payload is either:

- `DraftPayload.Text(text, JSON | TEXT | HEX | BASE64)` — editable; JSON and Text are sent as UTF-8, Hex and Base64 are decoded to their bytes by `PayloadCodec`, or
- `DraftPayload.Original(payload, reason)` — the received bytes, read-only, sent byte-for-byte. Used when the payload is above the 1,000,000-byte edit limit, or is not valid UTF-8 and was not copied for binary editing. Large originals are shown with the read-only viewer and held in the payload ledger as `DRAFT` (see [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)).

`DraftFactory`:

- `blank(profileId)`: empty JSON text, QoS 1, no retain.
- `copyFrom(record, profileId, editBinary)`: topic, QoS and MQTT 5 properties from the received record; **retain is always off** (spec §5). A non-UTF-8 payload within the edit limit becomes editable Hex when `editBinary` is set ("Edit as Hex"), otherwise read-only original bytes. It refuses a record whose payload or MQTT 5 properties were not kept, so an incomplete source never becomes a complete-looking replay (D24). `PublisherController.copyFrom` builds the draft on a worker and drops the result if any later copy, edit, reset or environment change happened meanwhile. Expiry is copied and flagged as such; non-UTF-8 correlation data becomes Base64. JSON detection uses the streaming formatter, so payloads Jackson only declines for its limits still count as JSON.
- `retainedClear(topic, profileId)`: zero bytes, retain on, QoS 1, no properties; preparing it sends nothing. Clearing several topics at once from the tree goes through `RetainedClearService` instead (see [Tree multi-select and actions](../runtime/tree-actions.md)).

**Edit limit** (D26). An edit or paste that would make a Text payload exceed 1,000,000 decoded bytes is rejected as a whole: draft and revision stay as they were, nothing is truncated, and the field shows the limit until the next accepted change. For Hex and Base64 the bound is the decoded size plus an allowance of 16,384 whitespace characters (`PayloadCodec.exceedsEditorBounds`).

**Encodings** (design §3.5). `switchEncoding` converts the current bytes losslessly between JSON/Text, Hex and Base64 on a worker; bytes that are not UTF-8 cannot become Text ("conversion error" shown, draft unchanged). Hex accepts complete digit pairs with any ASCII whitespace; Base64 must be standard Base64 with valid padding.

**Editor memory** (D34). The editor text of a Text draft occupies transient memory (two bytes per character); `EditorReservation` resizes that reservation with every new draft, and a draft that does not fit the application's transient envelope is refused so the previous one stays ("There isn’t enough memory …"). An `Original` payload is held through the memory governor as `DRAFT`; if the governor refuses, the controller returns to the last kept draft.

**Tickets.** Every draft replacement, edit, copy, reset or retarget bumps an intent counter. Work that finishes later — loading a payload from a file, recalling a recent send, loading a saved message — takes `payloadTicket` first and applies through `replaceIfCurrent(ticket)` only if nothing changed meanwhile, so a late result never overwrites newer work and never sends. See [Recent sends, saved messages and payload files](recent-sends-and-saved-messages.md).

## Validation

`DraftValidator.validate` (off the UI thread, cancellable during JSON validation) returns field errors shown next to the control: topic name rules (no wildcards), a payload that does not decode in its encoding (incomplete Hex pairs, invalid Base64, incomplete Unicode), JSON validity when the format is JSON (empty is allowed — no `{}` padding for clears), MQTT 5 property rules, "MQTT 5 properties can’t be sent on an MQTT 3.1.1 connection", and the broker's capabilities from the CONNACK — maximum QoS, retain availability and maximum packet size (estimated from the encoded draft). `toRequest` builds the immutable `PublishRequest`.

## Sending

`PublisherController.send()` checks that the target environment is connected and is the draft's profile, validates, then calls `PublishService.send`. `PublishService`:

1. Reads the active connection *before* the state, and refuses with "Not sent: <env> is no longer the active environment." if the connected profile differs from the draft's, or "Not connected to <env>." when not connected.
2. Limits outstanding operations to 8 ("Wait for earlier messages to finish sending (N in progress).").
3. Records a `PublishOperation` (id, profile, generation, topic, bytes, QoS, retain, status `Sending`) and sends on a background coroutine **through the connection captured in step 1**. If that connection is no longer active when the coroutine runs, it fails with "Not connected to <env>." — it never falls through to a newer connection. Once the service accepted the send, the controller records the draft in the workspace's recent sends (`PublishRecall`).
4. Maps the protocol outcome to a status line. Publish outcomes are logged with topic, size, QoS and retain (see [Diagnostics and logging](../operations/diagnostics-and-logging.md)).

### Outcomes

| Protocol outcome | Shown as |
| --- | --- |
| QoS 0 | "Published to <topic> on <env>: handed to the connection (QoS 0 has no acknowledgment)." |
| QoS 1 PUBACK | "… : PUBACK Success (0x00)." |
| **QoS 2** | "… : **PUBREC** Success (0x00)." on MQTT 5; "PUBREC received" on MQTT 3.1.1 |
| Error reason code | "Refused by <env>: Not authorized (0x87)." |
| Connection closed while sending | "Outcome unknown: the connection to <env> closed while sending. The message was not resent to <current env>." |

**How QoS 2 is reported.** HiveMQ client 1.4.1 completes a QoS 2 publish when the PUBREC arrives (its internal QoS-2-complete flag is a compile-time `false`), so the outcome is the PUBREC reason code, not PUBCOMP (decision D14). The adapter would report "PUBREC/PUBCOMP …" if the client ever delivered a complete result. A broker answering "No matching subscribers (0x10)" is a success code and is shown as is. An empty retained publish adds "This clears the retained value on this exact topic." The app never resends a message after an unknown outcome.

## Environment switch

**What happens to the draft.** A profile switch within a workspace emits a workspace reset; the `WorkspaceRuntime` responds by clearing runtime state and calling `PublisherController.resetWorkspace()`, which **discards the draft** (a blank draft for the current target) and its result line — except that an operation still `Sending` keeps its line so its final outcome (possibly "Outcome unknown…") stays visible. Setting a new target for another profile also replaces a draft that belonged to a different profile. So a draft copied in environment A can never be sent to B: the draft is gone, a held A draft is refused by `PublishService` as "no longer the active environment", and a send that raced the switch can only use A's captured connection. `IsolationIT` "draft from A is never published to B" checks this end to end with a spy subscriber on B.

## Round trips

`PublishRoundTripIT` (HiveMQ CE) verifies user property order and duplicate names, content type, response topic and binary correlation data, payload format indicator omitted/0/1 (decision D13), expiry omitted versus 0, retained clear on the exact topic only, an empty non-retained publish keeping the retained value, and 25 MB payloads.

## Related pages

- [Recent sends, saved messages and payload files](recent-sends-and-saved-messages.md)
- [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)
- [Tree multi-select and actions](../runtime/tree-actions.md)
- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
