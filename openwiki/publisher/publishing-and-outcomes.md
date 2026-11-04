---
type: architecture
title: Publisher and outcomes
description: The publish draft (text or original bytes), copy-from-incoming and retained clear, validation including MQTT 5 properties and broker capabilities, and PublishService's generation-bound sends with honest outcomes — including how a QoS 2 publish is reported and what happens to the draft when the environment changes.
tags: [publisher, mqtt5-properties, qos, retained, outcomes, isolation]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-5428bbda3c55e6580e8107b1
    resource: repo://docs/superpowers/plans/2026-11-03-mqtt-explorer-master.md
  - id: openwiki-source-fff836af5bcd52e8a5a5a30b
    resource: repo://src/main/kotlin/app/mqttexplorer/AppGraph.kt
  - id: openwiki-source-b24f685b9e4dab1c7b9b5d8b
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/HiveMq5Connection.kt
  - id: openwiki-source-33e38c9b3201ee983a557b93
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/PublishOutcome.kt
  - id: openwiki-source-96b3698e6e25f01cf0633e08
    resource: repo://src/main/kotlin/app/mqttexplorer/publisher/DraftFactory.kt
  - id: openwiki-source-dba64337517722bc3b82ce18
    resource: repo://src/main/kotlin/app/mqttexplorer/publisher/DraftValidator.kt
  - id: openwiki-source-e6c03e048daf35dce4635afa
    resource: repo://src/main/kotlin/app/mqttexplorer/publisher/PublishService.kt
  - id: openwiki-source-9d4be60d49db38ab40755414
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/publish/PublisherController.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Publisher and outcomes

## Draft model

The Publish tab owns exactly one `PublisherDraft`: revision, profile id, topic, payload, QoS, retain and `DraftProperties` (user properties as an ordered list of pairs, content type, payload format indicator *omitted / 0 / 1*, message expiry, response topic, correlation data as UTF-8 or Base64).

The payload is either:

- `DraftPayload.Text(text, JSON | TEXT)` — editable; sent as UTF-8, or
- `DraftPayload.Original(payload, reason)` — the received bytes, read-only, sent byte-for-byte. Used when the payload is above the 1,000,000-byte edit limit or is not valid UTF-8. Large originals are shown with the read-only viewer and held in the payload ledger as `DRAFT` (see [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)).

`DraftFactory`:

- `blank(profileId)`: empty JSON text, QoS 1, no retain.
- `copyFrom(record, profileId)`: topic, QoS and MQTT 5 properties from the received record; **retain is always off** (spec §5). Expiry is copied and flagged as such; non-UTF-8 correlation data becomes Base64. JSON detection uses the streaming formatter, so payloads Jackson only declines for its limits still count as JSON.
- `retainedClear(topic, profileId)`: zero bytes, retain on, QoS 1, no properties; preparing it sends nothing.

## Validation

`DraftValidator.validate` returns field errors shown next to the control: topic name rules (no wildcards), JSON validity when the format is JSON (empty is allowed — no `{}` padding for clears), MQTT 5 property rules, "MQTT 5 properties can’t be sent on an MQTT 3.1.1 connection", and the broker's capabilities from the CONNACK — maximum QoS, retain availability and maximum packet size (estimated from the encoded draft). `toRequest` builds the immutable `PublishRequest`.

## Sending

`PublisherController.send()` checks that the target environment is connected and is the draft's profile, validates, then calls `PublishService.send`. `PublishService`:

1. Reads the active connection *before* the state, and refuses with "Not sent: <env> is no longer the active environment." if the connected profile differs from the draft's, or "Not connected to <env>." when not connected.
2. Limits outstanding operations to 8 ("Wait for earlier messages to finish sending (N in progress).").
3. Records a `PublishOperation` (id, profile, generation, topic, bytes, QoS, retain, status `Sending`) and sends on a background coroutine **through the connection captured in step 1**. If that connection is no longer active when the coroutine runs, it fails with "Not connected to <env>." — it never falls through to a newer connection.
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

**What happens to the draft.** A profile switch emits a workspace reset; `AppGraph` responds by clearing runtime state and calling `PublisherController.resetWorkspace()`, which **discards the draft** (a blank draft for the current target) and its result line — except that an operation still `Sending` keeps its line so its final outcome (possibly "Outcome unknown…") stays visible. Setting a new target for another profile also replaces a draft that belonged to a different profile. So a draft copied in environment A can never be sent to B: the draft is gone, a held A draft is refused by `PublishService` as "no longer the active environment", and a send that raced the switch can only use A's captured connection. `IsolationIT` "draft from A is never published to B" checks this end to end with a spy subscriber on B.

## Round trips

`PublishRoundTripIT` (HiveMQ CE) verifies user property order and duplicate names, content type, response topic and binary correlation data, payload format indicator omitted/0/1 (decision D13), expiry omitted versus 0, retained clear on the exact topic only, an empty non-retained publish keeping the retained value, and 25 MB payloads.

## Related pages

- [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)
- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
