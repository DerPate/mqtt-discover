---
type: configuration
title: Profiles, saved settings and configuration
description: Environment profiles (host, protocol, TCP or WebSocket transport, None/TLS/mTLS security, trust, identity, subscriptions), the saved settings (Settings in profiles.json), SettingsStore with its atomic writes and SavedSettings as the only writer, config and log locations including the copy from the former mqtt-explorer directory, session-only secrets, runtime limits and system properties.
tags: [configuration, profiles, tls, websocket, secrets, limits]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-69ff905a7b0ea3cdda47a207
    resource: repo://src/main/kotlin/app/mqttdiscover/core/RuntimeLimits.kt
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-530350411df049babde0c3c2
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/SecretIdentity.kt
  - id: openwiki-source-7ff0c52a5fb02b3a2eab9433
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/SessionSecrets.kt
  - id: openwiki-source-d3085583d83127a3cb4e9032
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConfigLocation.kt
  - id: openwiki-source-c286ef179ad753e9ae2b1f20
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConnectionOptions.kt
  - id: openwiki-source-23ca00d346d8e894c1fc3b9f
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/EnvironmentProfile.kt
  - id: openwiki-source-7ab6ef7d502a36c08d4cf743
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfileValidator.kt
  - id: openwiki-source-a21527baf712bfac40d9740b
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/SavedSettings.kt
  - id: openwiki-source-fe26a62df574f462a62fc254
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/Settings.kt
  - id: openwiki-source-d6f008fc33787d6dcba24dc7
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/SettingsStore.kt
  - id: openwiki-source-65b89c5c7f8efbe4fa8da532
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/WillOptions.kt
  - id: openwiki-source-8886c5d3caa4351adb02c576
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/profiles/ProfilesDialogState.kt
  - id: openwiki-source-853e127e5a4bfb48c2f84c2b
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/ProfilesEditing.kt
  - id: openwiki-source-0a4e4936f784cfd1b4e21b1c
    resource: repo://src/main/kotlin/app/mqttdiscover/workspace/WorkspaceRuntime.kt
  - id: openwiki-source-de1e12adbba076f168bac15a
    resource: repo://src/test/kotlin/app/mqttdiscover/AppGraphTest.kt
  - id: openwiki-source-478486eb1ae610f4f753adac
    resource: repo://src/test/kotlin/app/mqttdiscover/profiles/SavedSettingsTest.kt
  - id: openwiki-source-a88b70b282a6c121c5bb6bfd
    resource: repo://src/test/kotlin/app/mqttdiscover/workspace/WorkspaceRuntimeTest.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Profiles, saved settings and configuration

## Environment profiles

An `EnvironmentProfile` (`profiles/EnvironmentProfile.kt`) describes one broker environment: id, name, host, port, client id, explicit protocol (`MqttVersion.V5` or `V3_1_1`, no fallback), transport, security mode, server trust, client identity, optional username, and saved subscription filters with QoS (decision D22), connection options (D35) and an optional Last Will.

- **Transport** (`Transport`): `Tcp` or `WebSocket(path)`, path `/mqtt` by default.
- **Security** (`SecurityMode`): `NONE` (plain), `TLS` (server certificate and host name verified, no client certificate) or `MTLS`. `encrypted` is true for TLS and mTLS.
- **Trust** (`TrustConfig`, TLS and mTLS): a CA certificate file, or the operating system trust store. Broker identity is always verified when encrypted.
- **Identity** (`IdentityReference`, mTLS only): separate PEM certificate chain and private key paths, or a PKCS#12/PFX bundle with an optional alias.
- **Connection options** (`ConnectionOptions`, D35): keepalive (default 30 s, 0–65,535), connection timeout (10 s, 1–300), automatic reconnect (on, 10 attempts with delays from 1 s up to 30 s), clean session (MQTT 3.1.1), clean start and session expiry (MQTT 5; expiry 0 by default, at most 4,294,967,295 s). Clean start applies on an explicit Connect; automatic recovery of a session with a non-zero expiry resumes it instead (`cleanStartFor`). The options are frozen with the profile when Connect is pressed.
- **Last Will** (`WillOptions`): off by default; topic, payload as editor text in Text/JSON/Hex/Base64 (decoded by the same `PayloadCodec` as the publisher), QoS, retain and MQTT 5 properties (delay, message expiry, content type, payload format, response topic, Base64 correlation data, user properties). MQTT 5 Will settings on an MQTT 3.1.1 profile are a validation error, never silently dropped. See [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md).

`normalized()` drops the trust and identity settings the security mode does not use before saving. Default ports are 1883 (TCP), 8883 (TCP + TLS), 8080 (WebSocket) and 8443 (WebSocket + TLS); in the profile dialog the port follows transport and security only while it is still one of these defaults, so a port the user typed is kept. A connected plain profile on a non-loopback host is flagged as unencrypted (`isLocalHost` checks `localhost`, `::1` and `127.x.x.x` by name, no DNS).

Profiles never contain secrets or message data (spec §7, §16). `ProfileValidator` checks on Save: valid connection options and Will, a unique non-blank name, host, port 1–65535, client id, trust when encrypted (a CA path when CA-file trust is chosen), identity paths for mTLS, a WebSocket path that starts with `/` and has no spaces, and valid, non-duplicate subscription filters. Profiles can be exported and imported: see [Profile import and export](profile-import-export.md).

**Saved subscriptions and open workspaces.** After a save, every open workspace hears about its own profile through `WorkspaceRuntime.profileSaved` (D53). A disconnected or failed workspace loads the saved subscriptions at once. A connected one keeps its session's subscriptions and holds the saved ones as pending until the next explicit Connect, which goes through `WorkspaceRuntime.connect`; an automatic reconnect does not apply them (D27). When several saves happen in between, the last one wins; saving without changing the subscriptions keeps the edits made in the session; deleting the profile drops anything pending. The Save notice then says that changes to the active profile apply after reconnecting.

## The saved settings

The **saved settings** (see `GLOSSARY.md`) are everything the app keeps between starts: the profiles, `lastActiveProfileId`, the window size and tree split, the open workspace tabs (`workspaces`, `selectedWorkspaceId`, D34), the tree layouts the user chose to keep (`treeLayouts`, D47) and the theme (`theme`, D48). The data class is `Settings`; until D51 it was called `ProfilesDocument` and its store `ProfileStore`. The file is still `profiles.json` and its JSON field names did not change with the rename.

`SettingsStore` reads and writes that one JSON file. The current schema version is 3: version 2 added `transport` and `security` (a version-1 file reads as TCP + mTLS through the field defaults), version 3 added connection settings, whose defaults keep older files meaning what they did; tree layouts and the theme are optional fields without a schema bump. Unknown properties are ignored. A file with a newer `schemaVersion` is refused before it is mapped (`Unsupported`, read-only), and saving refuses to overwrite such a file, so a newer app's fields are never dropped. Saved tabs come back disconnected on the next start; tabs whose profile no longer exists are skipped with a notice (see [Workspaces and tabs](../workspaces/workspace-runtime-and-tabs.md)). Paths are written exactly as chosen (a custom serializer avoids Jackson's URI form, which would mangle Windows paths on another OS).

- **Atomic writes.** `save` writes a sibling `.tmp` file and moves it over the target with `ATOMIC_MOVE` + `REPLACE_EXISTING`, then tells `SessionSecrets` which profiles still exist.
- **Malformed files.** `load` returns `Loaded`, `NotFound`, `Unsupported(version)` or `Malformed(message)`; a file whose profile has invalid connection options is also `Malformed`. A malformed file is never silently overwritten: the UI shows a configuration error banner, the settings are treated as read-only, and only an explicit user action from the banner (`startOver`) or saving new profiles moves the broken file aside as `profiles.json.broken-<yyyyMMdd-HHmmss>`.

### `SavedSettings`: the only writer

`SavedSettings` (package `profiles`, D51) loads the file once, holds the settings as Compose snapshot state, and is the only code that writes the file. `AppGraph` reads it when the graph is built and keeps the `SettingsStore` private, so nothing else in the app, the tests or the load probes writes the file behind its back; tests seed a file before building the graph, and probes save through `saveProfiles`. Its write policy is the same for every writer:

| Change | When it is written |
| --- | --- |
| Theme (`setTheme`) | At once, if the file is writable; otherwise it lasts for the session |
| Save profiles (`saveProfiles`) | At once; a broken file is moved aside first, a newer one is refused (`ProfilesSave.Refused`), a failed write returns `ProfilesSave.Failed` |
| Open tabs (`rememberTabs`), kept tree layouts (`keepTreeLayout`) | In memory; written with the window size when the window closes |
| Window size and split (`saveOnClose`) | On close, if writable; a failure is logged and never blocks closing |
| Broken-file reset (`startOver`) | Moves the broken file aside and starts empty settings that keep the chosen theme |

"Writable" means the file loaded or did not exist. The tour's sample workspace is never remembered as a tab or as the last active profile (D45). Removing a profile also drops its kept tree layout.

`SavedSettings.profileName(id)` gives a profile's display name and is safe to call from any thread: the publisher, retained clear and client-identity gate of every workspace use it off the UI thread. It replaced a hand-synced `AppGraph.profileNames` map.

- **Saving from the dialog** (`ui/ProfilesEditing.kt`, `saveAndApplyProfiles`) calls `saveProfiles`, then deletes the saved messages of profiles that were removed (D37; a failure there is reported in the notice, never thrown after the profiles are written), and tells every open workspace about its profile's new settings without reconnecting it. A profile that a workspace has open cannot be deleted.

### Locations (`ConfigLocation`)

| What | Linux | Windows |
| --- | --- | --- |
| Profiles | `$XDG_CONFIG_HOME/mqtt-discover/profiles.json`, else `~/.config/mqtt-discover/profiles.json` | `%APPDATA%\mqtt-discover\profiles.json` |
| Logs | `$XDG_STATE_HOME/mqtt-discover/`, else `~/.local/state/mqtt-discover/` | `%LOCALAPPDATA%\mqtt-discover\logs\` |
| Saved messages | `saved-messages.json` next to `profiles.json` | same |
| Last release check | `update-check.txt` next to `profiles.json` (only the time of the last check, D42) | same |

The app was called MQTT Explorer before D18. On start, `Main` calls `ConfigLocation.migrateLegacyProfiles`: when no `mqtt-discover` profiles file exists yet but one exists in the former `mqtt-explorer` directory, it is copied (through a temporary file and an atomic move, so a failed copy leaves nothing behind and the next start retries); the old file stays untouched.

The load harness relies on these locations: it points `XDG_CONFIG_HOME`/`XDG_STATE_HOME` (Windows `APPDATA`/`LOCALAPPDATA`) at a run directory so the app under test reads a generated profile instead of the user's own.

## Session secrets

PFX passwords, encrypted-key passwords and username passwords are prompted once per application session and kept only in `SessionSecrets`, an in-memory map keyed by `SecretIdentity` and `SecretKind`. A `SecretIdentity` is the profile ID plus its authentication context (host, port, username, transport, security, trust and identity after `normalized()`), so renaming a profile or changing unrelated options keeps the secret, while changing the broker or credentials needs it again. The cache and its callers own separate array copies; replaced or removed secrets are zeroed. After every profile save, `retainProfiles` drops secrets whose identity no longer matches any profile, and `AppGraph.shutdown` clears them all. A wrong PFX password removes the cached value and re-prompts with the error (see [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)).

## Runtime limits

`RuntimeLimits` holds the configurable resource bounds (master plan §5). Defaults:

| Limit | Default |
| --- | --- |
| UI flush interval | 250 ms (1–1,000 ms enforced) |
| Max payload accepted | 26,214,400 bytes (25 MiB) |
| Payload edit limit | 1,000,000 bytes (D26) |
| Formatting budget | 16,000,000 bytes |
| Viewer wrap | 100 columns |
| Shared payload budget | 536,870,912 bytes (512 MiB) |
| Ingress queue | 134,217,728 bytes and 200,000 records |
| History | 100,000 records |
| Topology | 100,000 exact topics and 67,108,864 estimated bytes (64 MiB, D25) |
| Tree preview | 2,048 bytes decoded, 140 characters shown |
| Transient working memory (formatting, diffs, file buffers, editor text) | 134,217,728 bytes (128 MiB) |

Since D34 the payload, ingress, history, topology and transient limits are application-wide envelopes shared by all open workspaces (see [Shared resource budget](../workspaces/shared-resource-budget.md)).

## System properties

| Property | Effect |
| --- | --- |
| `-Dmqttdiscover.report=<path>` | Enables the JSON diagnostics report and the frame-gap recorder |
| `-Dmqttdiscover.autoconnect` | Connects every restored workspace on start (load-test hook) |
| `-Dmqttdiscover.cycleTabs=<seconds>` | Rotates the selected workspace tab every N seconds (load-test hook) |
| `-Djava.util.logging.manager=org.jboss.logmanager.LogManager` | Set by the build for the app and every test task, so JBoss Logging binds to LogManager |

## Related pages

- [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)
- [Profile import and export](profile-import-export.md)
- [Recent sends, saved messages and payload files](../publisher/recent-sends-and-saved-messages.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
- [Themes, layout and window](../ui/themes-and-window.md)
- [About dialog and release update hint](../ui/about-and-update-hint.md)
