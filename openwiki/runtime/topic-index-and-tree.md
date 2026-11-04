---
type: architecture
title: Topic index and tree
description: How exact MQTT topics are parsed into a tree with O(depth) aggregate updates, how the topology limit marks the inventory incomplete instead of growing without bound, how previews come only from the exact topic, and how the virtualized Compose tree renders, sorts and navigates rows.
tags: [topic-tree, aggregates, topology-limit, preview, compose]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-214f9b4ffecf6a7240e4aabc
    resource: repo://src/main/kotlin/app/mqttexplorer/core/TopicNames.kt
  - id: openwiki-source-b35e708435e1c5b7aa3e0a19
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/PreviewText.kt
  - id: openwiki-source-c25dd4e22d4ec554cfa7dd19
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/TopicIndex.kt
  - id: openwiki-source-a5c5f01a5c69e52bb32bb509
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/TopicNode.kt
  - id: openwiki-source-cc242a05b3a138a87e76487b
    resource: repo://src/main/kotlin/app/mqttexplorer/runtime/UiBridge.kt
  - id: openwiki-source-9023db1f2f3f4fa8cf75a77c
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/tree/AgeFormat.kt
  - id: openwiki-source-d36261ccb191bf287d367506
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/tree/TreeKeyboard.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Topic index and tree

## Topic parsing

`TopicNames.levels` splits a topic on `/` and nothing else: topics are never trimmed, case-folded, Unicode-normalized or collapsed, so leading/trailing separators and empty levels are preserved (spec §15). An empty level is shown as "(empty level)" in the tree. Filter matching (`matches`, `validateFilter`) is separate from the display hierarchy.

## TopicIndex

`TopicIndex` is owned by the state-owner thread. Each `TopicNode` holds its segment, full path, depth, children, and:

- `latest`: the latest record on **this exact topic**, never a descendant's (spec §5, FR-05),
- `messageCount`: deliveries on this topic plus all descendants (duplicates included — the app cannot deduplicate business events),
- `descendantTopicCount`: distinct exact topics below it,
- `lastActivityNanos`: monotonic time of the latest delivery in the subtree.

`apply(record)` costs O(depth): find or create the node, bump `exactTopicCount` and ancestors' `descendantTopicCount` for a new exact topic, swap the `LATEST` ledger hold to the new payload, walk up the ancestors incrementing `messageCount` and activity, and mark each touched node dirty for the UI bridge. It also maintains the processing window used for the `PROCESSED_TO_HANDOFF` latency and display lag.

Exact topics whose latest value holds bytes are kept in least-recently-active order; the memory governor drops payloads from the front of that order under pressure (the node keeps its metadata).

## Topology limit

`topologyMaxTopics` (100,000 by default) is a resource safeguard, not a product limit (spec §6). Once the index holds that many exact topics, a delivery to a **new** topic is not added: it is counted in `untrackedDeliveries`, `inventoryComplete` becomes false, and it skips memory admission and history. Known topics keep updating. The tree header then reads "Topic limit reached: N deliveries to new topics are not shown." This "stop adding, mark incomplete" policy was kept in slice 4 instead of pruning least-active branches (decision O3, provisional pending user confirmation): a cardinality run of 130,000 new topics kept memory flat at about 730 MB with no ingress loss. Clear workspace and environment switches reset the index and the marker.

## Previews

`PreviewText.of` builds the tree's "Payload on this exact topic" column from `latest` only: `None` for structural rows, `Empty` for 0 bytes, `NotRetained` when the payload was declined, `Large(size, text)` above the edit limit, else `Text`. It decodes at most the first 2,048 bytes, shows at most 140 characters, collapses whitespace runs to single spaces, and leaves a multi-byte sequence cut at the window edge undecoded rather than showing U+FFFD.

## Tree UI

`TreePane` renders the rows of the latest `UiRevision` in a `LazyColumn` (virtualized: only visible rows compose). Rows contain only expanded branches, so collapsed subtrees cost nothing. `UiBridge` sorts children with `SEGMENT_ORDER` — case-insensitive, digit runs compared as numbers ("truck-2" before "truck-10"), exact string as tie-break — and caches the sorted list until a child is added.

Columns (agreed mockup): Topic (indented segment), Topics, Messages, Last (age such as `0.3s` or `4m`, from monotonic time, so wall-clock changes such as daylight saving do not affect it), and the preview. A single amber activity marker in the Last column is refreshed per flush, never per message. The header shows totals ("1,234 topics · 56,789 messages"), Collapse all and Clear workspace, plus the overload banners.

Keyboard (`TreeKeyboard`): Up/Down select the previous/next row; Right expands a collapsed branch or moves to its first child; Left collapses an expanded branch or selects the parent. Selection and expansion are separate actions.

## Tests

`TopicIndexTest` (exact parsing, aggregates, untracked policy), `PreviewTextTest`, `UiBridgeTest` (row reuse, ordering), `TreePaneUiTest` and `TreeIT` (tree against a real broker), `OverloadOutcomesTest`.

## Related pages

- [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)
- [History, payload ledger and memory governor](history-ledger-memory-governor.md)
