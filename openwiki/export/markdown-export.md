---
type: feature
title: Markdown (Jira) export
description: The readable sharing export added by D41 — a Markdown summary table and one section per message, with JSON pretty-printed, binary payloads omitted and long payloads shortened, written through the same held, part-file export path as JSON Lines.
tags: [export, markdown, jira, sharing, privacy]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-a9bd2386e76fed2101500d8b
    resource: repo://src/main/kotlin/app/mqttdiscover/export/ExportMarkdown.kt
  - id: openwiki-source-15d942fd54e3a01980772524
    resource: repo://src/main/kotlin/app/mqttdiscover/export/ExportModel.kt
  - id: openwiki-source-3ebcbdd3780c6967b6849853
    resource: repo://src/main/kotlin/app/mqttdiscover/export/JsonLinesExporter.kt
  - id: openwiki-source-9b7f1ffc1bcfaca6a349651e
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/export/ExportDialog.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Markdown (Jira) export

Decision D41 (design `docs/superpowers/specs/2026-12-12-markdown-jira-export-design.md`) adds a readable variant of the sharing export, meant to be attached to or pasted into a Jira ticket. The renderer is `export/ExportMarkdown.kt`; the export itself runs through `JsonLinesExporter` exactly like the JSON Lines export (snapshot and `EXPORT` holds on the state owner, `.part` file, atomic move, cleanup on failure or cancel; see [JSON Lines export](json-lines-export.md)).

## Choosing it

The export dialog (`ui/export/ExportDialog.kt`) has two purposes: **For scripts** and **For sharing (Jira)**. Under sharing it offers **Readable (Markdown)**, the default, and **Technical (JSON Lines)**; both options are disabled while "For scripts" is selected. Readable maps to `ExportMode.SHARING_MARKDOWN`, whose `extension` is `md`, so the suggested file name is `<profile>-<path>-yyyy-MM-ddTHH-mmZ.md`. Like the other sharing mode, the request carries an `ExportSource` and the status counters for the gap summary.

## Document layout

**Header** (`ExportMarkdown.header`): a heading `# Export: <scope path>` followed by a two-column table with the app version, environment (profile name), broker `host:port`, transport and security (`TCP`/`WebSocket (<path>)`, `no TLS`/`TLS`/`mTLS`), MQTT version (`5` or `3.1.1`), subscription filters (or `none`), scope (`topic …` or `subtree …`), message count, time range of the first and last record, export time and **Missing messages**. The last row lists, only when non-zero, evictions from history, records dropped before processing (ingress loss), rejected payloads, deliveries to untracked topics and "counts incomplete since …", followed by "(counted since session start or last clear)"; otherwise it says `none`.

**One section per message**, oldest first: `## <receivedAt> · <topic>`, then a line with QoS, retained or not, and the payload size, then the payload, then MQTT 5 properties when present.

- **Payload not held** (dropped by the memory governor): "Payload no longer in history." The record counts as unavailable in the Done message, like `payloadRetained=false` in JSON Lines.
- **Binary** (not strict UTF-8, checked with `ExportLines.isUtf8`): "Binary payload, N bytes, not shown."
- **JSON up to 1 MiB** (`FORMAT_LIMIT_BYTES`, D4's view-only limit) is pretty-printed with `JsonStreamFormatter` in a `json` fence; larger or non-JSON text is shown raw in a plain fence.
- **Shortening.** Text above 10,240 bytes (`SHORTEN_BYTES`, after formatting) is cut after the last newline that still keeps at least half of the limit, otherwise at a UTF-8 code-point boundary, and followed by "… shortened: X of Y bytes shown. The JSON Lines export has the full payload."
- **Fences** are at least three backticks and always one longer than the longest backtick run inside the payload, so a payload can't close its own block.
- **Properties**: content type, payload format, message expiry, response topic and correlation data *size* as a list, user properties as a table (duplicates kept). If the governor dropped the properties, the section says "MQTT 5 properties were not retained because of the memory limit."

Topics, table values and property names and values are escaped (`\ | * _ ` [ ] < > #`) and line breaks are collapsed to spaces, so a topic can't break a heading or a table row.

## Privacy

The header is built only from `ExportSource`, which has no field for the client ID, username, passwords or certificate and key files (same rule as D33). Correlation data is reported only as a byte count. `ExportMarkdownTest` checks that the header never contains the client ID or username.

## Tests

`ExportMarkdownTest` covers the header (source, scope, counts, time range, gaps, `none`), message headings, JSON and text fences, binary and missing payloads, fence length versus backtick runs, shortening at a line boundary, an early newline that must not shrink the excerpt, code-point-safe cuts, no formatting above 1 MiB, escaping, and listed or dropped properties. `JsonLinesExporterTest` and `ExportDialogUiTest` cover the mode end to end.

## Related pages

- [JSON Lines export](json-lines-export.md)
- [Payload viewer, formatting and search](../payload/viewer-formatting-search.md)
- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
