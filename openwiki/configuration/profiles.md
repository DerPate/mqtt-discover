---
type: configuration
title: Profiles and configuration
description: Environment profiles (host, protocol, TCP or WebSocket transport, None/TLS/mTLS security, trust, identity, subscriptions), the schema-versioned profiles document and its atomic writes, config and log locations including the copy from the former mqtt-explorer directory, session-only secrets, runtime limits and system properties.
tags: [configuration, profiles, tls, websocket, secrets, limits]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:57:28.618Z
sources:
  - id: openwiki-source-69ff905a7b0ea3cdda47a207
    resource: repo://src/main/kotlin/app/mqttdiscover/core/RuntimeLimits.kt
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-7ff0c52a5fb02b3a2eab9433
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/SessionSecrets.kt
  - id: openwiki-source-d3085583d83127a3cb4e9032
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConfigLocation.kt
  - id: openwiki-source-23ca00d346d8e894c1fc3b9f
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/EnvironmentProfile.kt
  - id: openwiki-source-e1eb6fa284161b7197b006d0
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfilesDocument.kt
  - id: openwiki-source-d3cbfb5acf5b87af72815cc9
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfileStore.kt
  - id: openwiki-source-7ab6ef7d502a36c08d4cf743
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ProfileValidator.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-8886c5d3caa4351adb02c576
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/profiles/ProfilesDialogState.kt
generated: { by: "claude-code", at: "2026-11-28T16:57:28.618Z" }
---

# Profiles and configuration

## Environment profiles

An `EnvironmentProfile` (`profiles/EnvironmentProfile.kt`) describes one broker environment: id, name, host, port, client id, explicit protocol (`MqttVersion.V5` or `V3_1_1`, no fallback), transport, security mode, server trust, client identity, optional username, and saved subscription filters with QoS (decision D22).

- **Transport** (`Transport`): `Tcp` or `WebSocket(path)`, path `/mqtt` by default.
- **Security** (`SecurityMode`): `NONE` (plain), `TLS` (server certificate and host name verified, no client certificate) or `MTLS`. `encrypted` is true for TLS and mTLS.
- **Trust** (`TrustConfig`, TLS and mTLS): a CA certificate file, or the operating system trust store. Broker identity is always verified when encrypted.
- **Identity** (`IdentityReference`, mTLS only): separate PEM certificate chain and private key paths, or a PKCS#12/PFX bundle with an optional alias.

`normalized()` drops the trust and identity settings the security mode does not use before saving. Default ports are 1883 (TCP), 8883 (TCP + TLS), 8080 (WebSocket) and 8443 (WebSocket + TLS); in the profile dialog the port follows transport and security only while it is still one of these defaults, so a port the user typed is kept. A connected plain profile on a non-loopback host is flagged as unencrypted (`isLocalHost` checks `localhost`, `::1` and `127.x.x.x` by name, no DNS).

Profiles never contain secrets or message data (spec §7, §16). `ProfileValidator` checks required fields on Save: a unique non-blank name, host, port 1–65535, client id, trust when encrypted (a CA path when CA-file trust is chosen), identity paths for mTLS, a WebSocket path that starts with `/` and has no spaces, and valid, non-duplicate subscription filters.

## The profiles document

`ProfileStore` persists one JSON document, `ProfilesDocument` (`schemaVersion`, `profiles`, `lastActiveProfileId`, optional `window` size and tree split). The current schema version is 2, which added `transport` and `security`; a version-1 document reads as TCP + mTLS through the field defaults, and unknown properties are ignored. Paths are written exactly as chosen (a custom serializer avoids Jackson's URI form, which would mangle Windows paths on another OS).

- **Atomic writes.** `save` writes a sibling `.tmp` file and moves it over the target with `ATOMIC_MOVE` + `REPLACE_EXISTING`.
- **Malformed files.** `load` returns `Loaded`, `NotFound`, or `Malformed(message)`. A malformed document is never silently overwritten: the UI shows a configuration error banner, the document is treated as read-only, and only an explicit user action from the banner (or saving new profiles) moves the broken file aside as `profiles.json.broken-<yyyyMMdd-HHmmss>`.
- **Window settings** are saved on close if the document is writable; a failure there never blocks closing.

### Locations (`ConfigLocation`)

| What | Linux | Windows |
| --- | --- | --- |
| Profiles | `$XDG_CONFIG_HOME/mqtt-discover/profiles.json`, else `~/.config/mqtt-discover/profiles.json` | `%APPDATA%\mqtt-discover\profiles.json` |
| Logs | `$XDG_STATE_HOME/mqtt-discover/`, else `~/.local/state/mqtt-discover/` | `%LOCALAPPDATA%\mqtt-discover\logs\` |

The app was called MQTT Explorer before D18. On start, `Main` calls `ConfigLocation.migrateLegacyProfiles`: when no `mqtt-discover` profiles file exists yet but one exists in the former `mqtt-explorer` directory, it is copied (through a temporary file and an atomic move, so a failed copy leaves nothing behind and the next start retries); the old file stays untouched.

The load harness relies on these locations: it points `XDG_CONFIG_HOME`/`XDG_STATE_HOME` (Windows `APPDATA`/`LOCALAPPDATA`) at a run directory so the app under test reads a generated profile instead of the user's own.

## Session secrets

PFX passwords, encrypted-key passwords and username passwords are prompted once per application session and kept only in `SessionSecrets`, an in-memory map keyed by profile and `SecretKind`. Replaced or removed secrets are zeroed; `forget(profileId)` drops one profile's secrets and `AppGraph.shutdown` clears them all. A wrong PFX password removes the cached value and re-prompts with the error (see [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)).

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

## System properties

| Property | Effect |
| --- | --- |
| `-Dmqttdiscover.report=<path>` | Enables the JSON diagnostics report and the frame-gap recorder |
| `-Dmqttdiscover.autoconnect` | Connects the last active profile on start (load-test hook) |
| `-Djava.util.logging.manager=org.jboss.logmanager.LogManager` | Set by the build for the app and every test task, so JBoss Logging binds to LogManager |

## Related pages

- [Connection lifecycle, transport and TLS](../connection/lifecycle-and-mtls.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
