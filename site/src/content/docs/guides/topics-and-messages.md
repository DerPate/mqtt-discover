---
title: Topics & messages
description: Browse the topic tree, inspect message history, search payloads, and understand local limits.
---

The left pane shows topics observed through your subscriptions. The right pane shows the selected topic's messages
and the publisher. The app does not list topics that the broker has never delivered to this client.

## Subscriptions

Enter a filter in the **Subscriptions** strip, choose a requested QoS, and press **Subscribe**.
The status beside each filter shows whether the broker accepted it. A failed filter is not evidence of an empty topic.

Filters use MQTT wildcards:

| Filter | Matches |
| --- | --- |
| `sensors/room-1/temperature` | One exact topic |
| `sensors/+/temperature` | Exactly one level in place of `+` |
| `sensors/#` | `sensors` and any descendant levels |

Use saved profile subscriptions for filters you want on future connections. The connection's subscription strip is
session state; changes there are not automatically written back into your saved profile.

## Navigate the tree

Expand a topic branch to browse its children. Rows show message counts, recent activity and payload previews.
Select a topic to inspect it. **Collapse all** folds the tree without removing the workspace's messages.

**Clear workspace** clears the app's local topic/message state. It does not delete broker-retained values.

## Search topics

Type into **Search observed topic paths** above the tree to show only matching topics and their parent levels,
including topics inside collapsed branches. The search ignores case and treats `+` and `#` as ordinary characters,
not as MQTT wildcards. It only searches topics this workspace has received; it does not ask the broker for others.
Clearing the search restores your previous expansion and selection. Counters, exports and retained clears always use
the real topics, never only the filtered rows.

## Follow messages or pin history

The inspector shows a short, bounded history for the selected topic. Select a history entry to pin that message
while newer messages arrive. **Back to latest** resumes following the latest message.

History is kept in memory and is subject to eviction. It is not a durable broker log.
A message kept while pinned can outlive its history entry; the inspector explains that state.

## Read and search a payload

Use **Formatted** or **Raw** in the inspector. The app supports JSON and plain-text inspection, with line information
and a **Find in payload** field. **Copy all** copies the original payload text, rather than a reformatted display.

**Hex** shows 16 bytes per row as hexadecimal pairs and **Base64** 48 bytes per row; the gutter shows each row's byte
offset. A payload that is not valid UTF-8 opens in Hex, and Raw and Formatted are unavailable for it, so bytes are
never replaced by substitute characters. Find works in the text views only.

**Save original payload…** writes the received bytes to a file, whatever view is shown. The file is written completely
or not at all.

## Compare messages

**Changes** compares the shown message with the previous one on its topic, or with a base you chose with
**Compare with…** in the history list. JSON is formatted before comparing. Changes needs UTF-8 text; for binary
payloads it asks you to use Hex or Base64 instead.

## Export history

**Export…** in the inspector header, or **Export messages…** and **Export subtree…** in the tree's context menu, write
the history of a topic or a subtree as JSON Lines, one message per line. "For sharing" adds a first line naming the
app version, environment, subscriptions, time range and missing messages; it never includes the client ID, the
username, passwords or key files.

Metadata includes topic, receive time, QoS, retain and applicable MQTT 5 properties.
If a payload or properties could not be retained because of a limit, the inspector says so.

## Large messages and local limits

Payloads above **1,000,000 UTF-8 bytes** are view-only. The viewer processes visible rows as you scroll.
Payload editing and pasting are limited to 1,000,000 UTF-8 bytes; an edit that exceeds that limit is rejected without
truncating the previous draft.

Topic inventory, message history and retained payloads are bounded. At a topic capacity limit, deliveries to new
topics may not appear in the tree; the header reports them as untracked. If messages are dropped before processing,
the header reports incomplete counts. Treat those indicators as limits on what this workspace observed.

## Copy and retained-message actions

The topic tree supports multi-selection and a context menu with **Copy latest message** and **Clear retained…**.
These actions include locally known descendant topics. The clear action requires a connection and confirmation.
Read [clearing retained messages](/guides/publishing/#clear-retained-messages) before using it.
