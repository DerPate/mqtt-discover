# Tree multi-select actions: clear retained and copy latest

**Status:** Approved 2026-11-12 (user). Agreed in conversation with the user on 2026-11-12, except for the items marked *(planner's call)*. A builder check was run on the draft, and its findings are worked in.

## Intent

When the user looks at a broker, they want to act on many topics at once: clear the retained messages under a branch they no longer need (for example `devices/old-line/…`), or copy the latest messages of several topics somewhere else (a ticket, a chat, a test fixture). Today the tree selects one topic at a time and has no context menu. Clearing a retained message works only for one exact topic, through **Clear retained message…** in the Inspect header, which prepares a publisher draft that the user then sends. Copying works only for one payload, through **Copy all** in the viewer.

## Goals

- Select several topics in the tree and open a context menu on them.
- Menu entry 1: **Clear retained…** sends a zero-byte retained publish to every topic in scope, after one confirmation.
- Menu entry 2: **Copy latest message** puts the latest payload of every topic in scope on the clipboard, in the format agreed below.
- Both actions cascade: a selected node includes every topic below it.

## Non-goals

- No change to the single-topic **Clear retained message…** in the Inspect header. It still prepares a draft and sends nothing by itself (spec §5, UC-06).
- No wildcard publish, and no attempt to find retained messages that this client never received.
- No deletion of local history, counters or tree nodes. A cleared topic stays in the tree. The zero-byte message that the broker delivers back appears as its latest message, like any other delivery.
- No new menu entries beyond the two above in this piece of work.

## Anti-goals (a failure even if it technically works)

- Sending anything without the confirmation, or sending to another environment than the one named in the confirmation.
- A confirmation count that differs from what is actually sent.
- Claiming that a broker-side retained message was cleared when only the publish result is known (spec §5 Dispatch and feedback).
- Freezing the UI, or starving ingress, while a large batch runs or a large copy is built.

## Behavior

### Selection (user)

- A plain click selects one topic, as today, and the Inspect pane shows it.
- Ctrl-click adds or removes a row. Shift-click selects the range of visible rows between the anchor and the clicked row.
- Right-click opens the context menu. *(planner's call)* If the right-clicked row is not part of the selection, the selection becomes that row alone first. This is the usual desktop behavior.
- *(planner's call)* The Inspect pane keeps showing the most recently clicked row (the anchor). Selected rows use the existing selected-row highlight. Escape reduces the selection to the anchor.
- *(planner's call)* Collapsing a node hides its selected descendants, but they stay selected. The cascade covers them anyway.
- *(planner's call)* Ctrl-click also moves the anchor, so Inspect follows the clicked row, even when that click deselects it (usual desktop behavior).
- *(planner's call)* The multi-selection lives on the UI side next to `SelectionState`; `runtime/Selection` keeps tracking only the anchor for Inspect. It is cleared on an environment switch, on a generation change and on Clear workspace, like `selectedPath` today.

### Scope of an action: cascade (user)

The scope is the union of the selected exact topics and every topic below each selected node that has a message in the local topic index, without duplicates, in tree order (depth-first, the order the tree uses). Structural nodes without a direct message contribute their descendants, never themselves: the exact-topic rule from spec §5 still holds.

Only topics this client has received can be in scope. Retained messages that never reached the tree are not touched: those outside the active subscriptions, untracked at the topic cap (D25), or published after the scope was computed. The confirmation says so.

*(planner's call)* The scope is computed once on the state-owner thread when the menu action is chosen, and is frozen. The confirmation count and the topics that are sent come from that same list. The environment, the `Generation` and the `MqttConnection` instance are captured in the same step, so the dialog, the scope and the target all come from one moment. The computation is one pass over the index in tree order. Its cost at 100,000 topics is measured against the 1 s display-lag gate; it is chunked only if the measurement requires it.

*(planner's call)* An exact topic that has children always cascades. To clear only that one topic, the user keeps using **Clear retained message…** in Inspect.

### Clear retained… (user)

1. The scope is computed. The menu entry is disabled when the scope is empty, when the state is not Connected, or while another clear batch is running *(planner's call: one batch at a time)*.
2. A modal dialog opens:
   - Title: **Clear retained messages**
   - "Send an empty retained message to **N topics** on **<environment>**."
   - When the scope includes topics below the selected nodes, an amber warning: "Includes M topics below the selected nodes."
   - The first 10 topics in scope, then "… and K more" *(planner's call on 10)*.
   - A note: "Only topics shown in the tree are cleared. Retained messages on topics this client has not received stay on the broker."
   - Buttons **Clear retained** (destructive style) and **Cancel**. Cancel is the default and the Escape action *(planner's call)*.
3. On **Clear retained**, each topic gets a publish with a zero-byte payload, retain on, QoS 1, and no MQTT 5 properties. This matches `DraftFactory.retainedClear`, and the same publish is used on MQTT 3.1.1.
4. The batch is bound to the environment, `Generation` and `MqttConnection` instance captured with the scope. A reconnect keeps the same `Generation` (`ConnectionManager.scheduleReconnect`), so every publish also checks `connections.activeConnection === conn`, as `PublishService` does. If either changes (environment switch, reconnect), or the dialog is still open when it changes, nothing more is sent: the dialog's confirm button is disabled with "The connection changed. Close and select again.", and a running batch counts the rest as "not sent". Nothing is rerouted or resent (spec §5).
5. *(planner's call)* The batch has its own window of 8 outstanding publishes, separate from `PublishService.outstanding`, so the user's own Send keeps working during a run. It does not write into the publisher's operation list.
6. *(planner's call)* Outcomes: a PUBACK with a reason code below 0x80 (including "No matching subscribers (0x10)", see D14) counts as sent; 0x80 and above counts as refused; a connection loss while waiting counts as "outcome unknown", as in the single-publish path.
7. Progress and the result appear in the status strip *(planner's call on placement)* in their own segment, separate from the short-lived `notice`: "Clearing retained: 120 of 400…" with a **Stop** action while running, then for example "Sent empty retained messages to 398 topics on <environment>; 2 refused (Not authorized)". The wording describes the publish result, not broker state (spec §5). The result stays until dismissed (×) or replaced by the next batch. This makes the status strip interactive for the first time; the mockup shows it.
8. **Retry the rest (user, 2026-11-12):** when a finished batch has refused, "not sent" or "outcome unknown" topics, the result line offers **Retry the rest**. It opens the same confirmation dialog with only those topics as a new frozen scope, bound to the environment, generation and connection that are current at that moment, and with the same rules (enabled only while Connected and no batch is running). Retrying against a different environment than the original batch's is not offered: the button is disabled after an environment switch. Topics whose outcome is unknown are included because a repeated empty retained publish is harmless.
9. *(planner's call)* Refused topics are listed in the log (topic and reason; never payloads, per the logging rules). The status line shows the counts and the first reason only.

The confirmation modal is a deliberate exception to spec §5's "No extra modal confirmation": that sentence stays true for the single-topic draft flow.

### Copy latest message (user)

The scope is computed in the same way. For each topic in scope with a latest record, append:

```
## <topic>
<payload>
```

Entries are separated by a newline (exact whitespace is the builder's call, as long as it is stable and tested). Payload text is decoded the same way **Copy all** does today: the original bytes decoded as UTF-8, at any size (D4 limits editing, not copying).

*(planner's call)* Placeholders instead of the payload, so the output is never silently wrong:
- A payload not retained in memory (`MessageRecord.payload == null`): `<payload not retained (memory limit)>`.
- A payload that is not valid UTF-8: `<binary payload, N bytes, not copied>`.
- A zero-byte payload: an empty line.

*(planner's call)* The total clipboard text is capped at 64 MB, enough for one 25 MB payload with room to spare. When adding the next entry would cross the cap, copying stops and the status strip says "Copied N of M topics; the clipboard limit is 64 MB." Otherwise it says "Copied latest messages of N topics." Copy works whether connected or not.

The text is built off the UI thread from immutable `Payload` references taken on the state-owner thread.

## Constraints

- Architecture rules (AGENTS.md): topic-index reads happen on the state-owner thread, the UI gets snapshots, and every publish is bound to a `Generation`.
- `PublishService` blocks a send when 8 are outstanding (`maxOutstanding`). A batch must pace itself within that window (or its own bounded window) instead of failing on topic 9. It must not push hundreds of entries into the publisher's 20-entry operation list, because that would erase the user's own recent results there.
- A batch can reach the exact-topic cap (100,000). The batch must not hold the UI thread or the state-owner thread while it waits on acknowledgments.
- Logging: topics, counts, QoS and outcomes only (`LoggingTest`).
- UI order of work (AGENTS.md): mockup first (`mockup/layout-mockup.html`: multi-select highlight, context menu, confirmation dialog, status line), then the spec, then code.
- Test-first. Unit tests for scope computation (cascade, structural nodes, de-duplication, ordering, frozen list), copy formatting (placeholders, cap), and batch outcomes (refusal, generation change, Stop, the outstanding window). Compose UI tests for Ctrl/Shift-click, right-click selection and the dialog. An integration test against HiveMQ CE: retained messages on a branch are gone for a fresh subscriber after the clear.

## Spec and decision-log changes (same commit as the spec update)

- New decision **D28**: tree multi-select, a context menu with **Clear retained…** and **Copy latest message**, cascade to descendants known locally, one confirmation, and a frozen scope. Agreed 2026-11-12 (user).
- Spec §5 Topic tree: add multi-select and the context menu.
- Spec §5 retained clearing: replace "Recursive/bulk retained clearing is outside the initial scope" with the bulk clear above and its limits.
- Spec §12 UC-06 / new UC-09 and §13 FR-10 / new FR: bulk clear and multi-copy with traceability.
- Spec §14 Agreed layout: the context menu, the dialog and the status line.

## Left to the builder

- Where the batch runner lives (a new class next to `PublishService`, or a batch API on it), as long as the constraints above hold.
- Exact visuals within the mockup's tokens and the menu's look.
- Keyboard equivalents (Shift+arrow, the menu key) are welcome but not required.
