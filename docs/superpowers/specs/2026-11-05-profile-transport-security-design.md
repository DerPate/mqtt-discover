# Profile transport and security modes — design

Status: draft for user review, 2026-11-05. Becomes decision D22 once approved.

## Intent

Today every profile connects over MQTT/TCP with mTLS (spec §2 "Mandatory mTLS", §7). The user also connects to a
local broker without any security, or over WebSocket, and to brokers that use TLS without a client certificate
(typically port 8883). Profiles should cover all of these, while existing mTLS profiles keep working unchanged.

## Goals

- Every profile has two independent settings:
  - **Transport:** `TCP` or `WebSocket`. WebSocket has a server path (default `/mqtt`).
  - **Security:** `None` (plain, unencrypted), `TLS` (server certificate and host name verified, no client
    certificate), or `mTLS` (exactly today's behavior).
- All six combinations connect, with MQTT 5 and MQTT 3.1.1: `tcp`, `ssl` (TLS/mTLS), `ws`, `wss` (TLS/mTLS).
- The optional username, with its password prompted per run, works in every mode (as today, `USERNAME_PASSWORD`).
- When a profile is connected **without encryption to a host that is not local**, the connection-state
  indicator is orange (`Tokens.warn`) instead of green.

## Non-goals

- Turning off server certificate or host name verification in TLS/mTLS modes. Broker identity is always verified.
- Custom WebSocket headers, sub-protocols other than the client default (`mqtt`), HTTP proxies.
- A connection test button. The dialog has none today (spec §14).
- Storing passwords. Nothing about secrets changes.

## Anti-goals

- Existing `profiles.json` files must not change meaning or fail to load. A profile written before this change is
  TCP + mTLS.
- No silent downgrade: a TLS/mTLS profile never falls back to plain, and a WebSocket profile never falls back to TCP.

## Decided by the user (2026-11-05)

- Both WebSocket variants: `ws://` and `wss://` with TLS or mTLS.
- TLS without a client certificate is a separate security mode (the user's "plain connections on 8883").
- Unencrypted connection to a non-local host: show the connected state in orange instead of green.

## Profile model

`EnvironmentProfile` gets:

- `transport: Transport`: sealed, `Tcp` or `WebSocket(path: String)`. Persisted with a `type` discriminator like
  `TrustConfig`. Missing in the file → `Tcp`.
- `security: SecurityMode`: enum `NONE`, `TLS`, `MTLS`. Missing in the file → `MTLS`.
- `trust: TrustConfig?`: required for `TLS` and `MTLS`, `null` for `NONE`.
- `identity: IdentityReference?`: required for `MTLS`, `null` otherwise.

Saving writes only the fields that apply (e.g. no `identity` for TLS). `schemaVersion` goes to 2. The reader
accepts 1 and 2, and a version-1 file reads as TCP + mTLS. This is a persistence-format change, which is why
the user has to approve this document.

## Connection

- `TlsMaterial.keyManagerFactory` becomes nullable. The TLS material loader loads trust only for `TLS` and trust
  plus identity for `MTLS`. For `NONE`, no TLS material is loaded at all. The key/bundle password is requested only
  for `MTLS`.
- `HiveMqConnectionFactory.transport` sets `sslConfig` only for `TLS`/`MTLS`, and `webSocketConfig(serverPath)`
  only for `WebSocket`. Host name verification stays the client's default endpoint identification.
- Error reporting: TLS errors stay as they are. A plain connection to a TLS-only port (or the reverse) surfaces as
  the existing connection error and is not specially diagnosed.

## UI

The mockup comes first, then spec §14, then code (AGENTS.md).

- **Profile dialog:** after Protocol, a **Transport** choice (TCP / WebSocket). WebSocket shows a **Path** field
  (default `/mqtt`, must start with `/`). Then a **Security** choice (None / TLS / mTLS). *Server trust* shows for
  TLS and mTLS. *Client certificate (mTLS)* shows only for mTLS. The username legend changes from "in addition to
  mTLS" to "optional". Values entered in hidden sections are kept while the dialog is open, but only saved if they
  apply.
- **Default port:** a new profile starts at TCP + mTLS on 8883 (as now). Changing transport or security moves the
  port to the matching default (TCP: 1883 / 8883; WebSocket: 8080 / 8443) only if the current port is still one
  of these four defaults. A port the user typed is kept.
- **Connection bar chip** (today `mTLS · file`): `mTLS · file` as before, `TLS · CA file name` or
  `TLS · system trust`, or `No TLS`. The host label gains a scheme only for WebSocket: `ws://host:port/path` or
  `wss://host:port/path`.
- **Connected state:** green "Connected" as today. If security is `NONE` and the host is not local, orange
  "Connected (unencrypted)". "Local" means the host string, compared case-insensitively, is `localhost`, an
  address in `127.0.0.0/8`, or `::1` / `[::1]`. No DNS lookup.
- **About dialog tag line** "Desktop client for HiveMQ brokers over mTLS" changes to "Desktop client for HiveMQ
  brokers".

## Validation on save

- Security `TLS`: trust required (CA file or system store), with the existing inline check for the CA file.
- Security `MTLS`: as today.
- Security `NONE`: no file fields.
- WebSocket path: non-empty, starts with `/`, no whitespace.

## Spec and decision log

- Spec §2 "Mandatory mTLS connection support" → "mTLS, TLS and unencrypted connections over TCP or WebSocket".
  Also update §5 (profile fields), §7 (title and the transport/security choice), §14 (dialog, chip, orange state),
  FR-02 and the UC-01 wording.
- Master plan: D22 with this summary, and a backlog/slice entry.

## Tests (test-first)

- Unit: profile JSON round trip for all modes, and a version-1 file loads as TCP + mTLS. The local-host classifier.
  The default-port rule. Dialog validation per mode. `stateLabel` orange for unencrypted non-local.
  `HiveMqConnectionFactory.transport` sets SSL/WebSocket config per mode.
- Compose UI: field visibility per security/transport. Chip text.
- Integration (HiveMQ CE, Testcontainers): connect, subscribe and publish round trip for TCP/None, TCP/TLS,
  WS/None, WSS/mTLS, WSS/TLS on MQTT 5, plus one MQTT 3.1.1 WebSocket case. The existing mTLS cases stay. The
  container config gets a WebSocket listener and a TLS listener with client authentication off (or optional).

## Left to the builder

- How the HiveMQ CE container config is extended (one container with several listeners is preferred).
- Exact Jackson mechanics for the defaults and the schema version.
- Whether the security choice is radio buttons or a segmented control, as long as it matches the mockup's style.
