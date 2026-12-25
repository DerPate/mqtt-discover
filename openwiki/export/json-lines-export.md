---
type: subsystem
title: JSON Lines export
description: How MQTT Discover exports runtime history for one topic or a subtree to a JSON Lines file — scopes and modes, the message and sharing-header line formats, what is never exported, EXPORT ledger holds, the part-file write with atomic move, and how progress and outcomes reach the status strip.
tags: [export, json-lines, history, ledger, secrets, slice-5]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-c109bec714908b8910868b3c
    resource: repo://src/main/kotlin/app/mqttdiscover/export/ExportLines.kt
  - id: openwiki-source-15d942fd54e3a01980772524
    resource: repo://src/main/kotlin/app/mqttdiscover/export/ExportModel.kt
  - id: openwiki-source-8a27d6e06a654ab332e340ef
    resource: repo://src/main/kotlin/app/mqttdiscover/export/ExportNames.kt
  - id: openwiki-source-3ebcbdd3780c6967b6849853
    resource: repo://src/main/kotlin/app/mqttdiscover/export/JsonLinesExporter.kt
  - id: openwiki-source-60105af08d4b4401554b6944
    resource: repo://src/main/kotlin/app/mqttdiscover/runtime/HistoryStore.kt
  - id: openwiki-source-a60b719dd5c35f888b388907
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/export/ExportController.kt
  - id: openwiki-source-9afc028024cd706cc652e3c0
    resource: repo://src/test/kotlin/app/mqttdiscover/export/JsonLinesExporterTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# JSON Lines export

Slice 5 (decision D33, design `docs/superpowers/specs/2026-11-28-slice-5-diff-export-design.md`) adds a bounded export of the session-only history. The writer is `export/JsonLinesExporter.kt`; despite its name it also writes the readable Markdown sharing export added by D41 (see [Markdown (Jira) export](markdown-export.md)), sharing the snapshot, hold, part-file and progress path described here. The line format is in `ExportLines.kt`, the request/progress model in `ExportModel.kt` and default file names in `ExportNames.kt`; the dialog and status-strip state are `ui/export/ExportController.kt` and `ExportDialog.kt`.

## Scopes, modes and entry points

- **Scope** (`ExportScope`): `Topic(path)` exports that exact topic's history; `Subtree(path)` exports the topic and everything below it, using `HistoryStore.recordsUnder`, which matches `path` and `path/…` but not `pathX` (so `a/b` covers `a/b/c` but not `a/bc`). There is no "all history" export.
- **Entry points**: "Export…" in the Inspect header (topic scope), and in the tree context menu "Export messages…" for a node without children or "Export subtree…" for any other single node (`exportScopeOf`); a multi-selection offers no export.
- **Mode** (`ExportMode`): `SCRIPTS` (**For scripts**) writes message lines only; `SHARING` (**For sharing (Jira)** → Technical (JSON Lines)) writes one header line first; `SHARING_MARKDOWN` (For sharing → Readable (Markdown), the default for sharing since D41) writes a `.md` file instead. In both JSON Lines modes every line is one JSON object, so `jq 'select(.kind == "message")'` works on both.

The dialog shows the scope and record count, then "Save to file…" opens the native save dialog with a suggested name: `<path>-yyyy-MM-ddTHH-mmZ.<ext>` (UTC; the extension comes from the mode, `jsonl` or `md`), prefixed with the profile name in both sharing modes, with `/ \ < > : " | ? *` and control characters replaced by `_`. Closing the save dialog keeps the export dialog open and starts nothing.

## Line formats

A **message** line (`kind: "message"`) has `topic`, `receivedAt` (ISO instant), `qos`, `retain`, `payloadSize`, `payloadRetained`, `payloadEncoding` and `payload`, `propertiesRetained` and `properties`:

- A payload that is strict UTF-8 is written as a string with `payloadEncoding: "utf8"` (an empty payload is an empty string); anything else is base64 with `payloadEncoding: "base64"`.
- A payload the memory governor did not keep is written with `payloadRetained: false` and null encoding and payload. It is never truncated or guessed.
- `propertiesRetained` is null for MQTT 3.1.1, `true` or `false` for MQTT 5. `properties` holds content type, payload format, message expiry, response topic, `correlationDataBase64` and the user properties as an ordered `{name, value}` array (duplicates kept).

A **header** line (`kind: "header"`, sharing mode only) has `format: "mqtt-discover-export"`, `formatVersion: 1`, `appVersion`, a `source` (profile name, host, port, transport and WebSocket path, security mode, MQTT version, subscription filters), the `scope`, the record count and oldest/newest reception times, `exportedAt`, and `gaps`: history evictions, ingress loss, payloads rejected, untracked deliveries and `countsIncompleteSince`, all counted since session start or the last clear.

## What is never exported

`ExportSource` is built from a profile with only the fields above. It has no field for the client ID, the username, passwords or certificate and key files, so none of them can reach a file. `JsonLinesExporterTest` checks the header for the client ID and username. Logging follows the project rule: the exporter logs the scope path and the outcome (counts, failure message), never payloads.

## Write path and memory

1. **Snapshot.** In one `owner.withState` call (under `NonCancellable`), the exporter takes the record references in scope, oldest first, and holds each as `Holder.EXPORT` in the payload ledger. Later eviction therefore cannot free a payload mid-export, and the ledger counts what the export keeps alive.
2. **Write.** On `Dispatchers.IO` it deletes any stale `<destination>.part`, then writes it (created new, 64 KiB buffer) with a Jackson `JsonGenerator`, one object plus `\n` per line (or, for `SHARING_MARKDOWN`, through `ExportMarkdown` as UTF-8 text), checking cancellation before each record and updating `ExportProgress.Running(written, total)`.
3. **Move.** It moves the part file onto the destination with `ATOMIC_MOVE, REPLACE_EXISTING`, falling back to a plain replace where atomic moves aren't supported. An existing destination is replaced.
4. **Release.** Whatever happened, the `EXPORT` holds are released on the owner thread in a `finally`, before the final progress state is published, so whoever sees the export end finds the records already released.

A cancellation or any failure (not only I/O, e.g. a full disk or an unexpected exception) deletes the part file, best effort, so the destination never holds half an export. An empty scope ends as `NothingToExport` without writing a file. `start` also installs a completion handler: a job cancelled before it ran, or one that died unexpectedly, still ends `Cancelled` or `Failed`, so the status strip never stays on "Exporting…" (a review finding fixed in `5cfca10`).

## Progress and outcomes

`ExportController` runs one export at a time and maps `ExportProgress` to `ExportUiState` for the status strip, with Cancel while running:

| Outcome | Text |
| --- | --- |
| Done | "Exported N records to file." plus, if some payloads were not kept, "N payloads were no longer available and are marked payloadRetained=false." (shown as a warning) |
| Failed | "Export failed: reason. Nothing was written to file." (access denied names the file) |
| Cancelled | "Export cancelled. Nothing was written to file." |
| NothingToExport | "Nothing to export: path has no messages in history." |

## Tests

- `JsonLinesExporterTest`: every line parses and scripts mode has no header; exact topic scope; the sharing header (source, scope, counts, gaps) and no client ID or username; WebSocket path; property ordering and duplicates; base64, empty and not-kept payloads; dropped properties; full disk, unexpected error, read-only directory (skipped on Windows), cancel before start and mid-export all leaving no file; holds released after finish or cancel; empty scope; replacing an existing file.
- `ExportNamesTest`, `ExportControllerTest` (save dialog flow, cancel, outcome copy, leaf vs subtree scope) and `ExportDialogUiTest`.

## Related pages

- [Markdown (Jira) export](markdown-export.md)
- [Changes view and message diff](../compare/changes-view-and-diff.md)
- [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
