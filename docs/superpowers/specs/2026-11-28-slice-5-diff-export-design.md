# Slice 5 — Message Diff and JSON Lines Export — Design

Date: 2026-11-28. Status: agreed in conversation with the user, design doc pending approval.
Replaces the open UI parts of `docs/superpowers/plans/2026-11-03-slice-5-diff-export.md` (tasks 2 and 4); its diff engine and exporter tasks stay valid with the changes below.

Spec: §5 (Message details and history, Optional comparison and export), §9 (slice 5), §13 (FR-11, FR-12), §14, §15.

## 1. Intent

When a retained topic changes, the user wants to see **what changed from one message to the next** without reading two payloads side by side by eye. That is the everyday case. Occasionally they need a broader comparison between two messages that are further apart.

Export is for **jq and scripts**: a topic's or a subtree's runtime history as JSON Lines. Teammates also attach exports to **Jira** tickets to point at a problem, so a sharing mode adds a self-describing header.

## 2. Goals, non-goals, anti-goals

Goals

- G1. One-click "what changed since the previous message" for the shown message of the selected topic.
- G2. Step through history and see each change in turn (click an older entry, its diff to its predecessor shows).
- G3. Compare any two messages of the same topic through a held **base**, without pausing reception.
- G4. Export one topic or a subtree to JSON Lines that jq can process without special cases.
- G5. A Jira mode whose header tells a reader where the data came from and whether data is missing.

Non-goals

- No pause/stop of the consumer. Pinning plus the fixed base slot is enough (user, 2026-11-28).
- No semantic JSON comparison (spec §5); text diff only, optionally after formatting.
- No side-by-side diff layout (user chose unified).
- No cross-topic comparison: the base belongs to the selected topic.
- No "all history" export scope (user named topic and subtree only).
- No import, replay or auto-load of exports (spec §16).

Anti-goals (failure even if it "works")

- Diff or export work that slows ingestion or the UI tick: all heavy work runs on payload workers or `Dispatchers.IO`; the state owner only takes snapshots and ledger holds.
- A stale diff appearing for a selection the user has left.
- A partial or half-written export file at the destination.
- An export that looks complete when messages were evicted or lost.
- Secrets in an export: no passwords, certificate/key paths or client ID.

## 3. Constraints (from the repo)

- Architecture rules in `AGENTS.md`: state changes and snapshots on the state-owner thread; generation binding; immutable `Payload`.
- Memory accounting (spec §5): diff inputs and results, and records held by an export, are counted in `PayloadLedger`.
- Payload rows are painted with `PaintedRowText`; the diff view uses the same painter (no Compose `Text` per row).
- Visible UI must be in the mockup and spec §14 first. The Changes view and the base slot were reviewed and approved in the visual companion (2026-11-28); they still need to be written into `mockup/layout-mockup.html` and §14. The export dialog has not been mocked yet.
- New dependency: `io.github.java-diff-utils:java-diff-utils:4.18` (Apache-2.0, no transitive dependencies, released 2026-10-18). Run `./gradlew suggestRuntimeModules` after adding it.

## 4. Approaches considered (diff engine)

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| A | java-diff-utils (Myers) with input budgets | Least code; unified hunks with context built in; not interruptible, so budgets bound runtime and stale results are dropped | **Chosen** (user, 2026-11-28) |
| B | Own Myers diff on line hashes | No dependency, cancellable inside the loop; a few hundred lines of tricky code to own | Rejected: only pays off if budgets prove too tight |
| C | Precompute diff to predecessor on arrival | Instant view; puts CPU/memory on every message on the state owner, breaks the 2,000 msg/s burst gate | Rejected |

Also checked (web, 2026-11-28): JGit `HistogramDiff` (pulls in JGit; the `java-diff-utils-jgit` add-on is stuck on JGit 5.13), Kotlin ports `kotlin-multiplatform-diff` / `diff-kotlin` (ports of older versions, small user base), google diff-match-patch (character-level, archived). None beats A here.

Risk kept in view: formatted JSON has many identical lines (`},`, `]`), where Myers can align hunks oddly. A test with a nested/reordered JSON payload checks the hunks are readable; if not, revisit (histogram diff or whitespace-trimmed line comparison).

## 5. Diff — behavior (decided)

### 5.1 Changes view

- Inspect's view switch becomes **Raw · Formatted · Changes**.
- Layout is **unified**: one column, line-number gutter, `−` rows (removed, error tint) and `+` rows (added, ok tint), unchanged context around each hunk, and collapsed runs shown as "… N unchanged lines …".
- Toolbar info: "vs previous · HH:MM:SS → HH:MM:SS · N lines changed", or "vs base · …" when a base is set. A **Copy diff** button copies the visible result.
- **Default comparison: shown message vs the message just before it** in that topic's history. Clicking an older history entry pins it as today and shows its diff to its predecessor, so stepping through the list walks the changes. The predecessor entry is marked with a thin bar in the history list.

### 5.2 Base for broader comparison

- Each history entry offers **Compare with…** (context action on the entry). It sets that entry as the **base**.
- The base moves into a **fixed slot above the history list**, outside the scrolling list: label "Base · pinned", time, size, and "no longer in history" when it has been evicted. The base stays held when traffic pushes it out of history.
- With a base set, the Changes view compares the shown entry against the base. **Clear base** returns to "vs previous".
- The existing pin banner gains the base: "Comparing with base from HH:MM:SS · N newer messages since HH:MM:SS · Back to latest".
- No pause: reception continues throughout.

### 5.3 Inputs and limits

- JSON payloads are formatted with `JsonStreamFormatter` before comparison (default). Non-JSON text is compared raw.
- Plan limits kept: 50,000 lines and 16 MB per side, a single line at most 10,000 characters, at most 20,000 output rows. Over a limit, the view shows a reason instead of a diff ("Comparison isn't available: … Try smaller messages.").
- Diff runs as a cancellable background job; changing selection, base or view cancels it, and a result for an outdated selection revision is discarded.

## 6. Export — behavior (decided)

### 6.1 Scope and entry points

- **Topic**: "Export…" in the Inspect header for the selected topic.
- **Subtree**: "Export subtree…" in the tree context menu (next to Clear retained… and Copy latest message).
- Both open a dialog with the **mode** choice, then the native save dialog. Progress with Cancel and the result line show at the start of the status strip, like the retained-clear batch (agreed in the mockup, 2026-11-28): "Exported N records to {file}." plus unavailable-payload notes (plan copy).

### 6.2 Format — "For scripts" (default)

- JSON Lines, one message per line, oldest first. Every line has the same fields: `kind: "message"`, topic, `receivedAt` (ISO-8601 UTC), qos, retain, payloadSize, payloadRetained, payloadEncoding (`utf8` | `base64` | null), payload, properties (MQTT 5, user properties as an ordered list of pairs) — the field list from the plan's task 3 plus `kind`.
- UTF-8 payloads as text, others as Base64; payloads no longer held are `payloadRetained: false`.
- Default file name: topic path with `/` → `_`, then the export time, e.g. `plant_line-2_press-2026-11-28T10-44Z.jsonl`.

### 6.3 Format — "For sharing (Jira)"

- Same message lines, preceded by **one header line** `{"kind":"header", …}`. jq users filter with `select(.kind == "message")`.
- Header content:
  - source: app version, profile name, broker host:port, transport and security (e.g. "TCP · mTLS"), MQTT version, active subscription filters;
  - content: scope (topic or subtree path), record count, oldest and newest receive time, export time;
  - gaps: history evictions, ingress loss, rejected payloads and untracked deliveries, plus `countsIncompleteSince` when set.
- **Never included**: passwords, certificate or key paths, **client ID** (user, 2026-11-28), user property values beyond what the records carry.
- File name prefixed with the profile name, e.g. `staging-plant_line-2_press-2026-11-28T10-44Z.jsonl`.

### 6.4 Safety

- Snapshot of record references in one state-owner call; records are held in the ledger until writing ends.
- Write `<destination>.part`, then atomic move; on failure or cancel, delete the `.part` file and report "Export failed: {reason}. Nothing was written to {file}."

## 7. Builder's calls (marked as mine, check while reading)

1. **Ledger holders**: add `Holder.COMPARE` and `Holder.EXPORT` instead of reusing `PINNED`, so the status/diagnostics accounting can tell them apart. The base, the predecessor and the shown record are held as `COMPARE` while a diff runs or a base is set.
2. **Diff output byte cap**: 20,000 rows × 10,000 characters could reach ~400 MB of strings. Add `maxOutputBytes` (8 MiB) to `DiffLimits`; above it the result is truncated with "Showing the first N changes." Result memory is counted as `COMPARE`.
3. **No predecessor**: the oldest entry in history (or a topic with one message) shows "No earlier message in history to compare with." Selecting the base itself shows "This is the base."
4. **Binary payloads** (invalid UTF-8) are declined for diff: "Comparison isn't available: the payload is not UTF-8 text."
5. **Base lifetime**: cleared on topic change, environment switch, reconnect generation change and Clear workspace (same rules as the pin).
6. **Gaps in the Jira header** are session totals at export time (the app keeps no per-time-range counters); the header labels them "since session start or last clear".
7. **Copy diff** text: unified style, lines prefixed `- `, `+ `, `  `, collapsed runs as `… N unchanged lines …`, preceded by a line naming both timestamps.
8. **Export dialog look** is not agreed yet: mock it in `mockup/layout-mockup.html` and get the user's agreement before implementing (repo rule).
9. **Copy text** not listed above follows the plan's wording.

## 8. Left to the builder

Class layout beyond the plan's interfaces, the exact hunk context size (plan: 3 lines), the test fixtures, and how the Changes view reuses `PaintedRowText` and the viewer virtualization.

## 9. Work order

1. Diff engine with budgets (plan task 1, plus output byte cap and the JSON-alignment test).
2. Mockup and spec §14 for the Changes view and base slot (as approved in the companion).
3. Changes view, base slot and compare controller.
4. JSON Lines exporter with both modes (plan task 3, plus `kind` and header).
5. Export dialog: mockup, user agreement, implementation.
6. Wiki update and exit gate (plan tasks 5 and 6); record decisions in the master plan's decision log.
