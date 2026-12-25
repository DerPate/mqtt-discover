---
type: feature
title: Recent sends, saved messages and payload files
description: How the publisher reuses messages — session-only recent sends in a shared bounded pool, named saved messages per profile in their own JSON file, and loading or saving raw payload bytes through bounded, atomic file I/O — and how late loads are kept from overwriting newer edits.
tags: [publisher, recall, saved-messages, files, memory]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T11:14:56.928Z
sources:
  - id: openwiki-source-3207d52a3e879620fef9d372
    resource: repo://src/main/kotlin/app/mqttdiscover/payload/PayloadFiles.kt
  - id: openwiki-source-d3085583d83127a3cb4e9032
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConfigLocation.kt
  - id: openwiki-source-c1baef632a83a7d963a5ce09
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PayloadFileController.kt
  - id: openwiki-source-a7759b130ba1789f94db594a
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublisherController.kt
  - id: openwiki-source-050185169d5ee6fe44d96753
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/Publishing.kt
  - id: openwiki-source-ffb2acda79b0ca8c264e08f4
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/PublishRecall.kt
  - id: openwiki-source-3177988b9ef36c08182db013
    resource: repo://src/main/kotlin/app/mqttdiscover/publisher/SavedMessageStore.kt
  - id: openwiki-source-853e127e5a4bfb48c2f84c2b
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt
  - id: openwiki-source-389dd503b1b0bf2defc17801
    resource: repo://src/test/kotlin/app/mqttdiscover/publisher/PublishingTest.kt
generated: { by: "claude-code", at: "2026-12-25T11:14:56.928Z" }
---

# Recent sends, saved messages and payload files

The Publish tab can start a draft from more than a received message (design §3.5, §3.6): "Recent sends…" recalls what this workspace sent in the current session, "Saved messages…" loads a message saved by name for the profile, and "Load payload from file…" puts a file's bytes into the draft. "Save original payload…" in the inspect pane writes a received payload's exact bytes to a file. None of these ever sends; they only fill the draft of the workspace they were started in.

## Never overwrite newer work

Every path that fills the draft later goes through the publisher's ticket (see [Publisher and outcomes](publishing-and-outcomes.md)): it takes `payloadTicket` before the work starts (before a file chooser opens, before a saved message is read) and applies with `replaceIfCurrent(ticket)` / `replacePayload` / `loadDraft`. Any edit, copy, reset or retarget in between bumps the controller's intent counter, the late result is dropped and the user sees "The draft changed while … was loading. Nothing was replaced." File loads also capture a `WorkspaceIntent`, so a file that arrives after its tab was closed or reset is discarded. Replacing a draft that has content (`isDirty`) asks first: the library asks before loading, and a file asks "Replace the payload in this draft with the selected file?" unless the draft's payload is empty. A loaded message is addressed to the current workspace's profile, never to the one it was sent to.

## Recent sends (session only)

`RecallPool` (one per application, in `AppGraph`) keeps the drafts accepted by Send, newest first: at most 50 per workspace and 200 overall, oldest evicted first. `PublishRecall` is one workspace's view of it; the publisher calls `recordAccepted` when the publish service started an operation, and the workspace runtime updates each entry's outcome text as the operation reports it. A row shows topic, outcome, size and QoS. `Publishing.recentSends` turns this workspace's entries into library rows, and `Publishing.loadRecent(id)` loads an entry's kept draft through the current ticket and closes the library; it returns false when the entry or its content is gone.

Content is bounded twice: an entry keeps its draft only if its payload is within the edit limit, and kept content is limited to 16 MiB (`RECALL_CONTENT_BYTES`) and reserved from the application's storage envelope (D34). The cost is a conservative heap estimate (UTF-16 for text, raw bytes for original payloads, plus topic and property strings and a fixed overhead). When either limit is short, the oldest entries lose their content first but keep their row ("Content exceeds recall limit", not loadable). Closing a workspace clears its entries and returns their reservations. Nothing is persisted.

## Saved messages (persistent, per profile)

`SavedMessageStore` keeps every profile's named messages in one versioned JSON file, `saved-messages.json` next to `profiles.json` (`ConfigLocation.savedMessagesFile`), separate from the profile document so profile import and export never touch it. Each record stores ID, profile ID, name, topic, the payload as Base64 of the decoded bytes, the encoding it was edited in, QoS, retain and the draft properties; no connection details, passwords or key material.

- **Bounds.** The file is limited to 32 MiB and each payload to 1,000,000 bytes. The size is checked before parsing, then the schema version, then the content; a newer version (`Unsupported`) or a malformed file is never rewritten, and changes are refused with a message instead.
- **Writes** go to a `.tmp` sibling and an atomic move; a write that fails reports "Saved messages could not be written: …", and a temporary file that can't be removed does not hide that error.
- **Names** are required and unique per profile. The library lists names, topics, sizes and QoS from an index that reads no payload; `load` decodes one message when it is loaded. A message whose bytes are not text in its encoding opens as Hex.
- **Deletion with the profile (D37).** Saving the profile dialog deletes the saved messages of every removed profile in one write per profile. The profiles are written first; if removing their messages fails, the notice reports it ("Profiles saved. Saved messages of removed profiles could not be deleted: …") and nothing is thrown.

`SavedMessagesController` (one per workspace) runs Save draft as…, Load, Rename and Delete on the IO dispatcher; only a valid Text draft within the edit limit can be saved. Logs name counts only, never payloads, names or property values (`LoggingTest`).

## Payload files

`PayloadFiles` reads and writes raw bytes on the IO dispatcher:

- **Load** checks the announced file size against the limit (25 MiB, the maximum payload), reads into a buffer of exactly that size, and fails instead of truncating if the file grew meanwhile; it never allocates more than the limit plus one byte. Every buffer is reserved from the application's transient envelope first, so a load that does not fit fails with "There isn’t enough memory to load this file right now." Errors become user-facing `PayloadFileException` messages ("Payload files are limited to … bytes.", access denied, file missing).
- **Save** writes in 64 KiB chunks to a `.part` sibling and moves it over the destination (atomically where supported); cancellation or failure deletes the part file.

`PayloadFileController` (inside the workspace's `Publishing`, D52) connects this to the draft: the loaded bytes go into the draft as Hex text, or as view-only original bytes above the 1,000,000-byte edit limit (`replacePayload`). The file dialogs come through the `PayloadFileChooser` port that `AppGraph` hands to every workspace, so tests never open a native dialog. Notices about loads and saves go out through `Publishing.notices`.

## The library dialog

`MessageLibrary.kt` renders both lists in one dialog. Which one is open is part of `PublishState.library` (`LibraryMode.RECENT` / `SAVED`, or null); `openLibrary(SAVED)` refreshes the saved list first, and loading or closing clears it. The dialog shows rows with Load (disabled when content was not kept), a confirmation before replacing a draft with content, and for saved messages Rename and Delete plus a name prompt that keeps its error until the next submit.

## Tests

- `PublishRecallTest`: per-workspace and total caps, content eviction before rows, storage reservations returned on clear.
- `SavedMessageStoreTest` and `SavedMessagesControllerTest`: round trip, unique names, size and version guards, malformed files left alone, load through the ticket.
- `PayloadFilesTest` and `PayloadFileControllerTest`: size limits, growing files, transient reservation, atomic save and cleanup, stale tickets and closed workspaces.
- `MessageLibraryUiTest`: rows, confirmation, rename and delete.
- `PublishingTest`: the library opens and closes through the state, a recent send loads into the draft, recent sends stay per workspace, file loads ask before replacing.
- `ProfilesEditingTest`: deleting a profile removes only its saved messages; a failing write keeps the saved profiles and is reported.

## Related pages

- [Publisher and outcomes](publishing-and-outcomes.md)
- [Profiles and configuration](../configuration/profiles.md)
- [Shared resource budget](../workspaces/shared-resource-budget.md)
