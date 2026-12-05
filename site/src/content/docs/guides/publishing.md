---
title: Publishing
description: Compose MQTT messages, reuse received payloads, choose QoS and retain, and clear retained messages.
---

Open the **Publish** tab to prepare a message. Check the target environment before every send.
The topic must be an exact publish topic, without subscription wildcards.

## Compose a message

1. Enter the **Topic**.
2. Choose **JSON**, **Text**, **Hex** or **Base64** and enter a payload.
3. Select QoS and whether **Retain** is needed.
4. Add MQTT 5 properties if your connection supports them.
5. Review the validation messages and summary, then press **Send**.

The result reports the publish outcome. It does not prove that every subscriber received or processed the message.
For QoS 2, the current HiveMQ client reports completion at PUBREC, so the result can read **PUBREC Success**.

## Reuse a received message

Select a message in **Inspect** and use **Copy to publisher**. Review its topic, payload, QoS, retain and properties
before sending: a received message's settings may not be what you want for a new publish.

Payloads above 1,000,000 UTF-8 bytes stay view-only. A copied original payload can remain available without enabling
text editing. If required payload data or MQTT 5 properties were not retained, the copy action is unavailable.
A small binary message opens in Hex.

## Payload formats and files

The payload editor works in four representations. Switching converts the payload explicitly and never sends; if the
bytes have no form in the chosen one (for example binary bytes as Text), the draft stays unchanged and the reason is
shown. Hex accepts pairs of hexadecimal digits, Base64 the standard alphabet with correct padding; spaces and line
breaks are allowed. While the text does not decode, **Send** is disabled: the app never sends earlier bytes instead.
The summary counts the decoded bytes.

**Load payload from file…** puts a file's bytes into the draft as Hex, or as view-only original bytes above the edit
limit. Files are limited to 26,214,400 bytes. If the draft already has a payload, the app asks before replacing it.

## Recent sends and saved messages

**Recent sends…** lists the messages this workspace sent during the session, with their outcome. A send refused by
the broker stays listed with the refusal. **Saved messages…** lists messages saved for this profile with
**Save draft as…**; they can be renamed and deleted and are kept until you delete them or their profile.
**Load draft** fills the draft for the current destination and never sends; if the draft has content, the app asks
first. Content above the edit limit is not kept for recall.

## MQTT 5 properties

On MQTT 5 connections, the publisher exposes the supported publish properties, including content type,
response topic, correlation data and user properties. Follow the broker and application contract for their meaning.

On MQTT 3.1.1 connections, MQTT 5 properties are unavailable. Topic, payload, QoS and retain still work.

## Retain and empty payloads

| Payload | Retain | Effect of the publish |
| --- | --- | --- |
| Non-empty | Off | A normal message; no new retained value |
| Non-empty | On | Asks the broker to keep this as the retained value for the exact topic |
| Empty | Off | An empty message; an existing retained value is kept |
| Empty | On | Asks the broker to clear the retained value for the exact topic |

Use **Empty payload** to prepare a zero-byte payload. Clearing a retained value does not clear the app's local history
or automatically affect any child topic.

## Clear retained messages

For one topic, prepare a publish with an empty payload and **Retain** enabled, then review and send it.

For several locally known topics:

1. Select rows in the topic tree and open the context menu.
2. Choose **Clear retained…**.
3. Review the captured topic scope and target environment in the confirmation.
4. Confirm the batch. Use **Stop** to stop further work, or **Retry the rest** where offered.

The scope includes locally known descendant topics; it cannot discover broker topics that this workspace has not seen.
Batch results describe publish outcomes, not a fresh audit of the broker's retained state.

**Clear workspace** is different: it only resets local state and sends no retained-clear publishes.
