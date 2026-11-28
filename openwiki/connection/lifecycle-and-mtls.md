---
type: subsystem
title: Connection lifecycle, transport and TLS
description: How MQTT Discover connects to a broker — the ConnectionManager state machine, generations and switches, the own reconnect loop, HiveMQ adapters for MQTT 5 and 3.1.1 over TCP or WebSocket, plain/TLS/mTLS material, actionable connect errors, and subscriptions with unsubscribe-first edits.
tags: [connection, mqtt, tls, mtls, websocket, reconnect, subscriptions]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:57:28.618Z
sources:
  - id: openwiki-source-073a96175db066211e437ab0
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/BackoffPolicy.kt
  - id: openwiki-source-6299011313d8b03cdb74f3f2
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/ConnectError.kt
  - id: openwiki-source-fc946a50e2084ae5d1744dee
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/ConnectionManager.kt
  - id: openwiki-source-36f8235d8622ef2b2b00c069
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/HiveMq5Connection.kt
  - id: openwiki-source-79207512de7dec8595632429
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/HiveMqConnectionFactory.kt
  - id: openwiki-source-95ed2a028b8d598c4b555886
    resource: repo://src/main/kotlin/app/mqttdiscover/mqtt/SubscriptionManager.kt
  - id: openwiki-source-443fb9109684afc48509f34f
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/HostLocality.kt
  - id: openwiki-source-aedce3ce2a1149040b0507ea
    resource: repo://src/main/kotlin/app/mqttdiscover/tls/TlsMaterialLoader.kt
generated: { by: "claude-code", at: "2026-11-28T16:57:28.618Z" }
---

# Connection lifecycle, transport and TLS

## Components

| Component | Responsibility |
| --- | --- |
| `ConnectionManager` | Lifecycle state machine, generations, reconnects, secret prompts; exposes `state`, `generation`, `connection` and `workspaceResets` flows |
| `TlsMaterialLoader` | Builds `KeyManagerFactory` / `TrustManagerFactory` from profile paths and a session secret; also inspects files for the profile dialog |
| `HiveMqConnectionFactory`, `HiveMq5Connection`, `HiveMq3Connection` | `MqttConnection` adapters over the HiveMQ MQTT client 1.4.1 (plus its WebSocket module) |
| `ConnectError` | Maps exception chains to actionable messages |
| `SubscriptionManager` | Desired filters (the strip) versus effective broker state |
| `SessionSecrets` | In-memory passwords, see [Profiles and configuration](../configuration/profiles.md) |

All `ConnectionManager` operations are serialized through one `Mutex` and launched `UNDISPATCHED`, so they apply in call order. Each session carries a `sessionId`; results from a superseded session are discarded (and their connection closed) instead of changing state.

## States

`Disconnected → Connecting → Connected`, with `SecretRequired`, `Reconnecting(attempt, nextAttemptInMs)`, `Disconnecting` and `Error(ConnectError)`. `Connected` carries the broker's capabilities (maximum QoS, retain available, maximum packet size) from the CONNACK, the live connection details shown in the connection bar, and `unencryptedRemote` when a plain (security `NONE`) profile points at a non-loopback host. It does not imply every subscription succeeded.

### Connect

1. **TLS material** (decision D22). Security `NONE` loads nothing. `TLS` loads only trust (CA file or system store), with no client certificate. `MTLS` loads trust and the client identity on the IO dispatcher; a missing password for a PFX bundle or an encrypted PEM key yields `SecretRequired`, and a wrong password removes the cached secret and re-prompts with the error. Any other TLS problem ends in `Error(Tls)`.
2. **Username.** If the profile has a username, its password must be in `SessionSecrets`, otherwise `SecretRequired(USERNAME_PASSWORD)`. If the broker rejects credentials on the first attempt, the cached password is dropped and the prompt shows the broker's reason.
3. **Transport.** `HiveMqConnectionFactory.transport` builds one HiveMQ transport config: host and port, an SSL config only when TLS material exists, and a WebSocket config with the profile's server path when the transport is WebSocket. Handshake (TLS and WebSocket), socket connect and MQTT connect are each bounded to 10 s.
4. **MQTT connect** with **clean start** (MQTT 5: `cleanStart=true`, session expiry 0; MQTT 3.1.1: clean session) and keep-alive 30 s (decision D7). The whole attempt is bounded by the manager's connect timeout (`Timeout`).

`ConnectError.from` walks the cause chain and turns failures into actionable text: untrusted server, hostname mismatch, client certificate rejected, refused (with MQTT 5 reason or 3.1.1 return code, marking bad credentials / not authorized), unreachable host/port, **WebSocket rejected** — a server that answers the WebSocket upgrade with plain HTTP gives "The server at host:port answered HTTP <status> instead of opening a WebSocket. Check the port and path." (D23; Netty's `WebSocketClientHandshakeException` is matched by class name because Netty is only on the runtime classpath) — timeout, TLS file errors, and otherwise "Connection failed: …".

### Reconnect

The app runs its own reconnect loop instead of HiveMQ's automatic reconnect (decision D8). `BackoffPolicy` doubles from 1 s up to 30 s and gives up after 10 attempts with `Error`. A loss is noticed through the client's disconnect callback; a silently dead link is noticed by keep-alive after about 45 s. A loss that arrives before the connect result is applied is remembered on the connection's listener and turns straight into a reconnect. The generation is kept, so the workspace survives; after reconnecting, desired subscriptions are re-sent (session-present is ignored). Retained values arrive again and count as new deliveries on the same topics — the tree does not duplicate. `IsolationIT` pauses the broker until at least two attempts have failed and checks that attempts count up one at a time with non-shrinking backoff.

### Disconnect and switch

- **Disconnect** ends the session (cancelling any pending reconnect) and returns to `Disconnected`.
- **Switch** (`switchTo`) increments the generation and emits a workspace reset *before* the replacement connection starts. The listener of every connection checks its own generation against the current one, so late callbacks from the old broker are counted as dropped and never reach the ingress queue. Connecting the same profile again keeps the generation.

## TLS material

- **PEM** (decision D3): BouncyCastle `PEMParser` reads the certificate chain and the key in PKCS#8, encrypted PKCS#8, PKCS#1 RSA, SEC1 EC or legacy encrypted PEM form.
- **PKCS#12/PFX**: opened with the session password; an alias picks one identity from a multi-identity bundle (an unknown alias lists the available ones).
- The key must match the first certificate of the chain. Key and chain go into an in-memory PKCS12 `KeyStore` for a `SunX509` `KeyManagerFactory`. Trust is either a CA file (in-memory trust store) or `null`, meaning the JVM default trust store.
- Hostname verification is the client's default endpoint identification; `HiveMqConnectionIT` pins the mismatch error.

## Subscriptions

`SubscriptionManager` holds `SubscriptionState(spec, status)` for each desired filter: `NotSubscribed`, `Pending`, `Active(grantedQos)`, `Failed(reason)`, `Removing` or `RemoveFailed(granted, reason)`. Edits in the strip apply to the running session only; they are never written back to the profile. On every new connection all desired filters (except ones being removed) are subscribed again. Broker calls are serialized, and a SUBACK or UNSUBACK is applied only if it came from the connection that is still active. When the connection goes away, every entry returns to `NotSubscribed` and entries that were leaving are dropped.

Editing an effective filter **unsubscribes first** (D27): the old entry shows `Removing`; only after the broker removed it is the replacement subscribed. If the unsubscribe is refused or fails, the old filter stays in effect and visible as `RemoveFailed` with the reason, and the replacement is not subscribed. Removing works the same way: a refused remove keeps the row. `matchesActive` counts `RemoveFailed` filters as still matching, because the broker still applies them.

## Tests

- `ConnectionManagerTest` (fake broker): state sequence, password prompts, backoff 1 s/2 s/4 s… and give-up after 10, generation on switch, late results after a switch, old-generation messages dropped, timeouts.
- `HiveMqConnectionFactoryTest` (transport config per transport and security), `WebSocketHandshakeErrorTest` (D23 mapping), `SubscriptionManagerTest` (D27 edits and removals).
- `HiveMqConnectionIT` (HiveMQ CE): trust, hostname mismatch, foreign client certificate, unreachable port, granted QoS per filter.
- `IsolationIT`: rapid switching between two brokers, network drop and resume, broker restart during a retained burst, disconnect during reconnect.

## Related pages

- [Architecture overview](../architecture/overview.md)
- [Profiles and configuration](../configuration/profiles.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
