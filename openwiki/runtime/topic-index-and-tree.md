---
type: subsystem
title: Topic index and tree
description: How topics become the tree — exact parsing on '/', the TopicIndex with exact-topic latest values and subtree aggregates in O(depth), the topology limits (100,000 exact topics and a 64 MiB structural budget), previews, ordering, rendering and keyboard navigation.
tags: [runtime, topics, tree, topology, previews, ui]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-69ff905a7b0ea3cdda47a207
    resource: repo://src/main/kotlin/app/mqttdiscover/core/RuntimeLimits.kt
  - id: openwiki-source-3ee131986a7ee552ef525ffa
    resource: repo://src/main/kotlin/app/mqttdiscover/core/TopicNames.kt
  - id: openwiki-source-e547fefc03a33e29423d5853
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/TreeLayout.kt
  - id: openwiki-source-b198459ec878b6c677bd3d34
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/PreviewText.kt
  - id: openwiki-source-705320f798aa60018c51014d
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/TopicFilter.kt
  - id: openwiki-source-eb27b383f9cec4f4f752745c
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/TopicIndex.kt
  - id: openwiki-source-eaaa855b0d29509641cc49a9
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/TopicNode.kt
  - id: openwiki-source-b86f451544d764b172bb63e2
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/UiBridge.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-a96f20965c113e1939dd8c7c
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/AgeFormat.kt
  - id: openwiki-source-2d1ae795862edbe8a26d4aca
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreeColumnsState.kt
  - id: openwiki-source-6c9fef7aec631bd177c047be
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreeKeyboard.kt
  - id: openwiki-source-33f81815efe8810697e4b8e6
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreePane.kt
  - id: openwiki-source-83068912734136e1bc2c2fdd
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/tree/TreeRow.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Topic index and tree

## Topic parsing

`TopicNames.levels` splits a topic on `/` and nothing else: topics are never trimmed, case-folded, Unicode-normalized or collapsed, so leading/trailing separators and empty levels are preserved (spec §15). An empty level is shown as "(empty level)" in the tree. Filter matching (`matches`, `validateFilter`) is separate from the display hierarchy.

## TopicIndex

`TopicIndex` exists once per workspace and is owned by that workspace's state-owner thread; nodes live in a `TopicStructure` that also tracks their estimated bytes. `canonical` rewrites a record on a known topic to the node's own path string, so history and the tree share one string per topic. Each `TopicNode` holds its segment, full path, depth, children, and:

- `latest`: the latest record on **this exact topic**, never a descendant's (spec §5, FR-05),
- `messageCount`: deliveries on this topic plus all descendants (duplicates included — the app cannot deduplicate business events),
- `descendantTopicCount`: distinct exact topics below it,
- `lastActivityNanos`: monotonic time of the latest delivery in the subtree.

`apply(record)` costs O(depth): find or create the node, bump `exactTopicCount` and ancestors' `descendantTopicCount` for a new exact topic, swap the `LATEST` ledger hold to the new record (payload and MQTT 5 properties), walk up the ancestors incrementing `messageCount` and activity, and mark each touched node dirty for the UI bridge. It also maintains the processing window used for the `PROCESSED_TO_HANDOFF` latency and display lag.

Exact topics whose latest value holds payload or property bytes are kept in least-recently-active order; the memory governor drops payloads and properties from the front of that order under pressure (the node keeps its metadata and marks the properties as not retained).

## Topology limit

Two resource safeguards, not product limits (spec §6), decide whether a new exact topic is admitted (`admission`, shared by `apply` and the state owner's `wouldTrack`, and allocating nothing to decide):

- `topologyMaxTopics` — 100,000 exact topics (`EXACT_LIMIT`);
- `topologyBudgetBytes` — 64 MiB of estimated node and path-string bytes (`STRUCTURE_LIMIT`, D25). A new path is preflighted with a conservative estimate of the nodes it would add; one that doesn't fit is untracked with no partial nodes.

Both limits apply per workspace **and** as application-wide envelopes shared by all open workspaces (D34): `apply` reserves one exact topic and the new nodes' structural bytes from the `AppResourceBudget` before creating anything (`reserve`). Another workspace may have used the envelope since `admission` looked, so the reservation can still refuse; Clear workspace and closing the workspace return everything at once (see [Shared resource budget](../workspaces/shared-resource-budget.md)).

An existing exact topic always updates; a structural ancestor receiving its first message counts as a new exact topic. When a new topic is refused, the delivery is not added: it is counted in `untrackedDeliveries`, `inventoryComplete` becomes false, and it skips memory admission and history. Known topics keep updating. The tree header then reads "Topic limit reached: N deliveries to new topics are not shown.", or "Topic capacity reached: …" when the most recent refusal was the structural budget. This "stop adding, mark incomplete" policy was kept in slice 4 instead of pruning least-active branches (decision O3, provisional pending user confirmation): a cardinality run of 130,000 new topics kept memory flat at about 730 MB with no ingress loss. Clear workspace and environment switches reset the index, the rejections and the marker.

## Previews

`PreviewText.of` builds the tree's "Payload on this exact topic" column from `latest` only: `None` for structural rows, `Empty` for 0 bytes, `NotRetained` when the payload was declined, `Large(size, text)` above the edit limit, else `Text`. It decodes at most the first 2,048 bytes, shows at most 140 characters, collapses whitespace runs to single spaces, and leaves a multi-byte sequence cut at the window edge undecoded rather than showing U+FFFD.

## Topic search

Above the tree, "Search observed topic paths" filters the tree to the observed topics whose **full path** contains the text, case-insensitively (`TopicFilter.matches`). The query is sent to the state owner (`setTopicQuery`), so it is applied there with the revision's other state: `TopicFilter` walks the index, counts matches, and returns the matching nodes with all their ancestors in tree order; it recomputes only when the query or the index topology (`topologyRevision`, bumped by every new exact topic) changed, so cached nodes keep their live counters and latest payloads. While a search is active, `UiBridge` shows exactly these rows (expanded regardless of the user's expansion state), the header shows "N matches" once the result for the typed text has arrived, Collapse all and the expand toggles are disabled, and Clear search returns to the normal tree with the user's expansion untouched. Clear workspace and an environment reset clear the query. Search covers topics only, never payloads (evidence in `docs/evidence/2026-12-05-topic-search/`).

## Tree UI

`TreePane` renders the rows of the latest `UiRevision` in a `LazyColumn` (virtualized: only visible rows compose). Rows contain only expanded branches, so collapsed subtrees cost nothing. `UiBridge` sorts children with `SEGMENT_ORDER` — case-insensitive, digit runs compared as numbers ("truck-2" before "truck-10"), exact string as tie-break — and caches the sorted list until a child is added (`TopicScope` uses the same order when it collects descendants for tree actions).

Columns (agreed mockup): Topic (indented segment), Topics, Messages, Last (age such as `0.3s` or `4m`, from monotonic time, so wall-clock changes such as daylight saving do not affect it), and the preview. A single amber activity marker in the Last column is refreshed per flush, never per message. The header shows totals ("1,234 topics · 56,789 messages"), Collapse all (disabled while a topic search is active) and Clear workspace, plus the overload banners. While a search is active the search line shows "N matches" once the state owner has applied the typed query, and Clear search restores the normal tree.

### Column layout (D44, D47)

The tree is laid out from its pane width (`TreeColumns.layout` in `ui/tree/TreeRow.kt`), so a value is shown whole or not at all and hidden columns are named:

- **Topic width.** A grip on the Topic header sets it (at least 100 dp; double-click returns to automatic). Automatic means the Topic column needs at least 170 dp and shares the free space with the preview by weight. A set width is capped so Messages and Last (when on) keep their room.
- **Giving way.** When the columns don't fit next to the Topic column, the preview (needs 120 dp) goes first, then Topics, then Messages; Topic and Last stay unless switched off. This replaced D44's fixed pane-width thresholds.
- **Count columns** are at least 58 dp (Topics) and 76 dp (Messages) and grow to fit the workspace totals, since no row counts more than the totals (D44).
- **Columns ▾** (on the search line, and right-click on the column header; `ColumnsMenu`) switches Topics, Messages, Last and the preview on or off and shows the Topic width with an Automatic button. A "Hidden: …" line names columns that gave way, and switched-off ones with "(off)", and opens the menu.
- **Keep this layout after restart** (off by default) hands every change to `SavedSettings.keepTreeLayout`, which stores a `TreeLayout(off, topicWidthDp)` per profile in the saved settings' `treeLayouts` (no schema bump, see [Profiles and settings](../configuration/profiles.md)); otherwise the layout lasts for the session. `TreeColumnsState` holds the session layout per workspace and seeds it once from the kept one. The tour's sample workspace gets the menu without Keep.
- **Rail.** The whole tree can fold to a narrow rail (D44) and back; the caller owns the list state, so the scroll position survives. In a narrow tree the search field keeps its line and the counts wrap below it.

Keyboard (`TreeKeyboard`): Up/Down select the previous/next row; Right expands a collapsed branch or moves to its first child; Left collapses an expanded branch or selects the parent. Selection and expansion are separate actions. Multi-select, the context menu and its actions are described in [Tree multi-select and actions](tree-actions.md).

## Tests

`TopicIndexTest` (exact parsing, aggregates, untracked policy), `TopicFilterTest` and `TopicFilterLoadTest` (matching, ancestors, order, a 100,000-topic index), `PreviewTextTest`, `UiBridgeTest` (row reuse, ordering), `TreeColumnsTest` and `TreeColumnsStateTest` (giving way, Topic width cap, keep), `TreeMenuUiTest`, `TreePaneUiTest` and `TreeIT` (tree against a real broker), `OverloadOutcomesTest`.

## Related pages

- [Ingress, state owner and UI bridge](ingress-state-owner-ui-bridge.md)
- [Tree multi-select and actions](tree-actions.md)
- [Themes, layout and window](../ui/themes-and-window.md)
- [First start and guided tour](../ui/first-start-and-tour.md)
- [History, payload ledger and memory governor](history-ledger-memory-governor.md)
