---
type: configuration
title: Profiles and configuration
description: Environment profiles, the schema-versioned profiles.json document with atomic writes and malformed-file recovery, OS configuration and log locations, session-only secrets, runtime limits and the app's system properties.
tags: [configuration, profiles, secrets, runtime-limits, persistence]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-949ec026eb86cd825429ab85
    resource: repo://src/main/kotlin/app/mqttexplorer/core/RuntimeLimits.kt
  - id: openwiki-source-a39eaa3890c0b45ca113e71e
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/SessionSecrets.kt
  - id: openwiki-source-7b07ffed43a33b86a55cf66c
    resource: repo://src/main/kotlin/app/mqttexplorer/profiles/ConfigLocation.kt
  - id: openwiki-source-e7058a41ecca1a2002903d7b
    resource: repo://src/main/kotlin/app/mqttexplorer/profiles/ProfileStore.kt
  - id: openwiki-source-d56dbc425b61aef38f7d68d4
    resource: repo://src/main/kotlin/app/mqttexplorer/profiles/ProfileValidator.kt
  - id: openwiki-source-bef0e289176915ea8de54fb9
    resource: repo://src/main/kotlin/app/mqttexplorer/ui/App.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Profiles and configuration

## Environment profiles

An `EnvironmentProfile` describes one broker environment: id, name, host, port, client id, explicit protocol (`MqttVersion.V5` or `V3_1_1`, no fallback), server trust, client identity, optional username, and saved subscription filters with QoS.

- **Trust** (`TrustConfig`): a CA certificate file, or the operating system trust store. Broker identity is always verified.
- **Identity** (`IdentityReference`): separate PEM certificate chain and private key paths, or a PKCS#12/PFX bundle with an optional alias.

Profiles never contain secrets or message data (spec §7, §16). `ProfileValidator` checks required fields on Save: a unique non-blank name, host, port 1–65535, client id, a CA path when the CA-file trust is chosen, identity paths, and valid, non-duplicate subscription filters.

## The profiles document

`ProfileStore` persists one JSON document, `ProfilesDocument` (`schemaVersion`, `profiles`, `lastActiveProfileId`, optional `window` size and tree split). Paths are written exactly as chosen (a custom serializer avoids Jackson's URI form, which would mangle Windows paths on another OS).

- **Atomic writes.** `save` writes a sibling `.tmp` file and moves it over the target with `ATOMIC_MOVE` + `REPLACE_EXISTING`.
- **Malformed files.** `load` returns `Loaded`, `NotFound`, or `Malformed(message)`. A malformed document is never silently overwritten: the UI shows a configuration error banner, the document is treated as read-only, and only an explicit user action (or saving new profiles) moves the broken file aside as `profiles.json.broken-<yyyyMMdd-HHmmss>`.
- **Window settings** are saved on close if the document is writable; a failure there never blocks closing.

### Locations (`ConfigLocation`)

| What | Linux | Windows |
| --- | --- | --- |
| Profiles | `$XDG_CONFIG_HOME/mqtt-explorer/profiles.json`, else `~/.config/mqtt-explorer/profiles.json` | `%APPDATA%\mqtt-explorer\profiles.json` |
| Logs | `$XDG_STATE_HOME/mqtt-explorer/`, else `~/.local/state/mqtt-explorer/` | `%LOCALAPPDATA%\mqtt-explorer\logs\` |

The load harness relies on this: it points `XDG_CONFIG_HOME`/`APPDATA` at a run directory so the app under test reads a generated profile instead of the user's own.

## Session secrets

PFX passwords, encrypted-key passwords and username passwords are prompted once per application session and kept only in `SessionSecrets`, an in-memory map keyed by profile and `SecretKind`. Replaced or removed secrets are zeroed; `AppGraph.shutdown` clears them all. A wrong PFX password removes the cached value and re-prompts with the error (see [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)).

## Runtime limits

`RuntimeLimits` holds the configurable resource bounds (master plan §5). Defaults:

| Limit | Default |
| --- | --- |
| UI flush interval | 250 ms (1–1,000 ms enforced) |
| Max payload accepted | 26,214,400 bytes (25 MiB) |
| Payload edit limit | 1,000,000 bytes |
| Formatting budget | 16,000,000 bytes |
| Viewer wrap | 100 columns |
| Shared payload budget | 536,870,912 bytes (512 MiB) |
| Ingress queue | 134,217,728 bytes and 200,000 records |
| History | 100,000 records |
| Topology | 100,000 exact topics |
| Tree preview | 2,048 bytes decoded, 140 characters shown |

## System properties

| Property | Effect |
| --- | --- |
| `-Dmqttexplorer.report=<path>` | Enables the JSON diagnostics report and the frame-gap recorder |
| `-Dmqttexplorer.autoconnect` | Connects the last active profile on start (load-test hook) |
| `-Djava.util.logging.manager=org.jboss.logmanager.LogManager` | Set by the build for the app and every test task, so JBoss Logging binds to LogManager |

## Related pages

- [Connection lifecycle and mTLS](../connection/lifecycle-and-mtls.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
