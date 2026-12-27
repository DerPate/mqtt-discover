# Changelog

Notable changes to MQTT Discover. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and versions follow [Semantic Versioning](https://semver.org/) (D17). The version itself lives only in
`gradle.properties`. Published release notes for the website are in `site/src/content/releases/`.

## Unreleased

## [0.4.1] - 2026-12-27

### Changed

- When the window moves to another screen or runs past the screen's usable area, the log records its
  position, size, screen and display scale (geometry only), to track down a window that once grew behind the Windows
  taskbar.

### Fixed

- An open **Clear retained messages** dialog stays open when you switch to another workspace tab and back; before, the
  tab switch closed it.

## [0.4.0] - 2026-12-16

### Added

- Small screens: the window fits a 1366×768 laptop (minimum 960×600). Below 1440 dp the top bar gets compact, the topic
  tree drops columns as it narrows and names what it hid, and the tree can fold to a rail. In a narrow Inspect pane, the
  history folds, the payload toolbar wraps and extra actions move into a **More** menu. Status counters that don't fit
  go behind **+N more**, while the connection state and the update hint always stay whole.
- First start: until a profile is saved, a welcome card offers **Create a profile**, **Take the tour** and **Import
  profiles…**. The tour runs in eight steps on sample data, connects to no broker and stores nothing. You can take it
  again from About.
- Tree columns: drag the line after **Topic** to set its width (double-click for automatic). **Columns ▾** next to the
  search field, or a right-click on the column header, switches Topics, Messages, Last and the payload preview on or
  off. **Keep this layout after restart** saves the layout with the profile; otherwise every start begins with all
  columns and automatic width.

### Changed

- Dialogs fit the screen, and tooltips look the same everywhere.

### Fixed

- On Windows, upgrading with the MSI installs into the existing folder without asking whether to use a folder that
  already exists.

## [0.3.0] - 2026-12-12

### Added

- Update hint: once a day at most, the app checks whether a newer release is available and then shows
  **Update available · vX.Y.Z** in the status bar, or **Security update · vX.Y.Z** in amber for a release that fixes a
  security issue. Clicking it opens the downloads page; if no browser starts, the link stays in the status bar to click
  or copy. Nothing is downloaded or installed automatically, and a failed check shows nothing.
- Readable Jira export: "For sharing (Jira)" now writes Markdown by default (a summary table, then each message with
  JSON pretty-printed, binary payloads left out and long payloads shortened); JSON Lines is still available.

### Changed

- The profiles dialog is split into tabs (General, Security, Subscriptions, Advanced) instead of one long form.
- A pinned message has one way back to live messages: **Back to latest** in the pinned banner. The "Follow latest" link
  under the history is gone.
- Checkboxes are smaller, with rounded corners, matching the fields and buttons.

### Fixed

- On Linux HiDPI displays that announce their scale only through `Xft.dpi` (GNOME with XWayland scaling), the app
  is no longer drawn too small.
- On Linux, the dock shows the app's icon for its window.
- A long payload with a line break near its start no longer shrinks to its first line in a shortened export.

## [0.2.2] - 2026-12-06

### Fixed

- The website is published again with each release: the 0.2.1 Release job stopped at the website step because a
  deploy test still expected an rsync option the deploy script no longer passes.

No changes to the app itself.

## [0.2.1] - 2026-12-06

### Fixed

- On Windows, reading the app's memory use stalled every open tab for 12 to 50 ms once a second, delaying tree
  updates and incoming messages. Memory is now read on a background thread.

## [0.2.0] - 2026-12-05

### Added

- Workspace tabs: open up to four profiles side by side. Each tab has its own connection, topic tree, history,
  draft and recent sends; tabs you leave keep receiving. Open tabs come back, disconnected, on the next start.
- Two workspaces can't use the same broker and client ID at the same time; the second one is told which tab holds it.
- Search over observed topic paths in the tree, without losing tree navigation.
- Changes view: compare a message with the previous one or with a chosen base (text diff).
- JSON Lines export of a topic's or a subtree's history, with an optional sharing header.
- Hex and Base64 payload views, for any payload including binary ones, and "Save original payload…" to write a
  received payload's exact bytes to a file.
- Publisher: edit payloads as Hex or Base64 without losing bytes, load a payload from a file, resend from
  "Recent sends…", and keep named messages per profile in "Saved messages…".
- Per-profile connection settings: keepalive, connection timeout, automatic reconnect, clean start and session
  expiry (persistent sessions), and an optional Last Will.
- A resumed broker session keeps unchanged subscriptions instead of subscribing again.
- Export selected profiles to a file and import them with a preview (keep, replace or import as copy). Exports
  never contain passwords or key contents.
- The status bar shows the memory of the whole app ("App memory").

### Changed

- Storage, incoming-message queue, history and topic limits are shared by all open workspaces, so several tabs stay
  within the same memory ceiling as one.
- Deleting a profile also deletes its saved messages (D37).

### Fixed

- Saving profiles no longer fails when a deleted profile's saved messages can't be removed; the notice reports it.
- A temporary file that can't be removed no longer hides the real error when saving messages or exporting profiles.
- A finished or cancelled export reports its end only after it has released the exported messages from memory.

## [0.1.1] - 2026-11-28

### Changed

- The Release job stops when the tag does not match the version in `gradle.properties`.
- The website is deployed by the Release job and links the files of the tagged release (D32).

No changes to the app itself.

## [0.1.0] - 2026-11-28

First release, for Linux (AppImage, tar.gz, DEB, RPM, Arch package) and Windows (MSI, ZIP).

### Added

- Saved environment profiles; one environment is active at a time.
- Per-profile transport (TCP or WebSocket) and security: none, TLS, or mTLS with PEM files or PFX/PKCS#12 bundles,
  with no fallback between modes. An unencrypted connection to a remote host shows "Connected (unencrypted)".
- MQTT 5, with MQTT 3.1.1 as a per-profile fallback (no silent downgrade).
- Editable subscription patterns.
- A virtualized topic tree with subtree counters, last activity and payload previews.
- A short, bounded message history per topic; a selected message stays fixed while newer ones arrive.
- JSON and plain-text inspection with formatting and search. Payloads above 1 MB are view-only.
- A publisher that can start from any received message, with MQTT 5 properties, zero-byte payloads and clearing
  of retained messages.

[0.4.1]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.4.1
[0.4.0]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.4.0
[0.3.0]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.3.0
[0.2.2]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.2.2
[0.2.1]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.2.1
[0.2.0]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.2.0
[0.1.1]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.1.1
[0.1.0]: https://github.com/DerPate/mqtt-discover/releases/tag/v0.1.0
