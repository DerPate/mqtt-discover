# Readable (Markdown) Jira Export — Design

Date: 2026-12-12. Follows D33 (slice 5 export, `2026-11-28-slice-5-diff-export-design.md` §6). To be recorded as D41.

## Intent

The "For sharing (Jira)" export writes JSON Lines with a header line. That suits technical readers, but business readers
want to open a ticket and read what happened (which environment, when, which messages) without a tool. Add a Markdown
format to the sharing mode. JSON Lines stays available for technical exports.

## Goals, non-goals, anti-goals

- Goal: a Markdown file a person can read as is: a summary first, then the messages oldest first.
- Goal: the same facts as the JSON Lines header (app version, environment, broker, subscriptions, scope, time range,
  count, missing messages) and the same privacy rules (§6.4).
- Non-goal: Jira wiki markup (Server/Data Center), rendering inside the app, a Markdown option for "For scripts".
- Anti-goal: a file so large or noisy that it is unreadable (Base64 dumps, multi-megabyte payloads inline).
- Anti-goal: anything the JSON Lines header leaves out (client ID, username, passwords, certificate/key paths, MQTT
  property values beyond what the JSONL message lines already carry) appearing in the Markdown.

## Approaches

1. **Format choice inside the sharing card (chosen).** "For sharing (Jira)" gets a choice **Readable (Markdown)** ·
   **Technical (JSON Lines)**, Markdown first and default. Keeps two modes; the choice sits where the audience is.
2. Third card "For reading (Markdown)". Simpler UI code, but splits "sharing" across two cards and repeats the privacy
   text.
3. Replace the sharing JSONL with Markdown. Loses the technical sharing export the user wants to keep.

## Behavior (decided)

### Dialog
- The sharing card shows the two format options under its text; they are active only while the card is selected.
- File name follows the format: `<profile>-<scope>-<stamp>.md` or `.jsonl` (`ExportNames`).
- The hint line about Base64 applies to JSON Lines; for Markdown it reads that binary payloads are not shown and long
  payloads are shortened.
- Mockup first (`mockup/layout-mockup.html`), then spec §14 text, then code.

### Document
- `# Export: <scope path>` (topic or subtree, worded as in the dialog).
- Summary table: app version, environment (profile), broker host:port, transport/security, MQTT version, subscriptions,
  scope, messages, time range (oldest → newest), exported at, missing messages (session gap counters, "none" when all
  zero), with "counted since session start or last clear".
- One `##` section per message, oldest first: time and topic in the heading; QoS, retain and size on one line;
  payload in a fenced code block. JSON payloads are pretty-printed (`json` fence); other UTF-8 text in a plain fence.
- Binary (non-UTF-8) payload: "Binary payload, N bytes, not shown." Payload no longer held: "Payload no longer in
  history."
- Payloads over 10 KB (UTF-8 bytes, after formatting) are cut at a line boundary (only when that keeps at least half
  the limit; otherwise at a character boundary, so an early line break cannot leave a one-line excerpt) with "… shortened: N of M bytes shown.
  The JSON Lines export has the full payload."
- MQTT 5 properties when present: user properties as a two-column table, other set properties (content type, payload
  format, expiry, response topic) as a short list; correlation data as "N bytes". "Properties not retained" note when
  the memory limit dropped them.
- Markdown-sensitive text (topic, property names/values in tables) is escaped; code fences use a fence longer than any
  backtick run in the payload.

## Constraints
- Same exporter pipeline as JSON Lines: streamed write, progress, cancel, generation binding, `Dispatchers.IO`.
- Logging rules unchanged: no payloads or property values in logs.

## Builder's calls (check while reading)
- 10 KB threshold; times in UTC ISO-8601 like the JSONL; escape set limited to `\ ` `|` `*` `_` `` ` `` `[` `]` `<`
  `>` `#`.

## Left to the builder
- Class layout (e.g. a `MarkdownExporter` next to `JsonLinesExporter`, or a format strategy), how `ExportRequest`
  carries the format.
