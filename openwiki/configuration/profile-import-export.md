---
type: feature
title: Profile import and export
description: How selected profiles are exported to a versioned MQTT Discover JSON envelope and imported back through a preview with keep, replace, copy or add choices that applies to the profile dialog's working copy only.
tags: [profiles, import, export, configuration]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T10:35:09.282Z
sources:
  - id: openwiki-source-4e65272ad035f0436568add0
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfileMerge.kt
  - id: openwiki-source-2edffcdb09969f90ac969289
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfileTransfer.kt
  - id: openwiki-source-d6f008fc33787d6dcba24dc7
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/SettingsStore.kt
  - id: openwiki-source-49953009c781f209f554bdc5
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/profiles/ProfileImportDialog.kt
generated: { by: "claude-code", at: "2026-12-25T10:35:09.282Z" }
---

# Profile import and export

Profiles can be moved between machines from the profile dialog ("Import…" and "Export…", design §3.8 in `docs/superpowers/specs/2026-12-05-profile-transfer.md`). The file format and its bounds live in `profiles/ProfileTransfer.kt`, the merge rules in `profiles/ProfileMerge.kt`, and the dialog panes and their state in `ui/profiles/ProfileImportDialog.kt`.

## The envelope

An export is a pretty-printed JSON object `{ "format": "mqtt-discover-profiles", "formatVersion": 1, "profiles": [...] }`, written with the same Jackson mapper as the saved settings (`SettingsStore.mapper`), so every profile field round-trips: transport, security, trust and identity references, username, subscriptions, connection options and Last Will settings. It holds configuration only: never passwords, key contents, history, recent sends or saved messages. Certificate and key paths are written as strings exactly as entered, so a Windows path stays readable on Linux.

Reading and writing keep the same bounds, so every export can be imported: at most 100 profiles and 16 MiB. Writing goes to a `.part` sibling first and moves it over the destination (atomically where the file system allows); on an I/O failure the part file is removed on a best-effort basis and the user sees "The profiles could not be exported: …".

## Reading an import

`ProfileTransfer.read` checks, in order, before mapping any profile:

1. the file size (over 16 MiB is refused);
2. `format` must be `mqtt-discover-profiles` ("This is not an MQTT Discover profile export.");
3. `formatVersion` above 1 needs a newer app;
4. more than 100 profiles is refused.

Then each profile is mapped and checked on its own: an ID that occurs twice is refused, and every profile must pass `ProfileValidator` against itself (the message names the profile). Name clashes with existing profiles are not an error here; the merge resolves them. A successful read also reports, per profile ID, the certificate and key files that do not exist on this machine (CA file, PKCS#12 bundle, PEM chain and key), so the preview can warn without blocking the import. Unreadable or malformed files become `ImportRead.Failed` with a one-line reason.

## Merge preview and choices

`ProfileMerge.preview` matches imported profiles to existing ones by profile ID and records the dialog's profile-list `revision`. Each item offers:

| Imported profile | Choices | Default |
| --- | --- | --- |
| New ID | Add profile, Skip | Add |
| Existing ID | Keep existing, Replace existing, Import as copy | Keep |

`ProfileMerge.apply` produces the whole merged list or nothing. Replacements keep their position and ID, copies get a new ID `<id>-copy-<n>` and the name `<name> (copy <n>)` with the first free `n`, additions go to the end, and every other profile stays as it is. Every changed or added profile is validated against the merged list; any problem refuses the whole merge (`Invalid`). If the dialog's profiles changed after the preview was built, the result is `Stale`: the dialog rebuilds the preview, clears the choices and asks the user to check them again, so an import never overwrites an edit made meanwhile.

## The dialog

`ProfileTransferState` belongs to the profile dialog. An applied import only replaces the dialog's working copy (`ProfilesDialogState.replaceProfiles`); nothing is written until the user presses Save, and no open connection changes ("Changes apply on Save. Connections continue with their current settings."). The preview also reminds that certificate and key paths refer to local files. Export starts with the selected profile ticked, lists every profile as a checkbox, and writes the ticked ones through a save-file chooser; a `ProfileTransferException` stays in the pane as its message.

## Tests

- `ProfileTransferTest`: round trip of every setting with Windows paths kept verbatim and no secrets in the file; missing local files reported; unknown format, newer version, duplicate IDs and oversized files refused; export limits; invalid profile named; a failed export whose part file can't be removed still reports the write error.
- `ProfileMergeTest`: matching and default choices; replace, copy and keep in one validated list; a stale preview; an invalid result refused as a whole.
- `ProfileImportDialogUiTest`: export writes the chosen profiles; import applies choices to the working copy without saving; cancel changes nothing.

## Related pages

- [Profiles and configuration](profiles.md)
