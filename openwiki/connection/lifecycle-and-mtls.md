---
type: architecture
title: Connection lifecycle and mTLS
description: How ConnectionManager drives connect, secret prompts, reconnect backoff, disconnect and profile switches with connection generations; how TLS material is loaded from PEM or PKCS#12; and how SubscriptionManager keeps desired filters in step with what the broker granted.
tags: [mqtt, mtls, connection, reconnect, subscriptions, hivemq]
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T07:42:12.144Z
sources:
  - id: openwiki-source-4b0678f00e15e644d94f6277
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/BackoffPolicy.kt
  - id: openwiki-source-b0505cdf57ca76bc43011b97
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/ConnectionManager.kt
  - id: openwiki-source-b24f685b9e4dab1c7b9b5d8b
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/HiveMq5Connection.kt
  - id: openwiki-source-e72df0408d2d65937631c5e6
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/HiveMqConnectionFactory.kt
  - id: openwiki-source-5cfc612f990c2282f430b180
    resource: repo://src/main/kotlin/app/mqttexplorer/mqtt/SubscriptionManager.kt
  - id: openwiki-source-64bfa152d76ad3c66db07708
    resource: repo://src/main/kotlin/app/mqttexplorer/tls/TlsMaterialLoader.kt
generated: { by: "claude-code", at: "2026-11-04T07:42:12.144Z" }
---

# Connection lifecycle and mTLS

## Components

| Component | Responsibility |
| --- | --- |
| `ConnectionManager` | Lifecycle state machine, generations, reconnects, secret prompts; exposes `state`, `generation`, `connection` and `workspaceResets` flows |
| `TlsMaterialLoader` | Builds `KeyManagerFactory` / `TrustManagerFactory` from profile paths and a session secret; also inspects files for the profile dialog |
| `HiveMqConnectionFactory`, `HiveMq5Connection`, `HiveMq3Connection` | `MqttConnection` adapters over the HiveMQ MQTT client 1.4.1 |
| `SubscriptionManager` | Desired filters (the strip) versus effective broker state |
| `SessionSecrets` | In-memory passwords, see [Profiles and configuration](../configuration/profiles.md) |

All `ConnectionManager` operations are serialized through one `Mutex` and launched `UNDISPATCHED`, so they apply in call order. Each session carries a `sessionId`; results from a superseded session are discarded (and their connection closed) instead of changing state.

## States

`Disconnected → Connecting → Connected`, with `SecretRequired`, `Reconnecting(attempt, nextAttemptInMs)`, `Disconnecting` and `Error(ConnectError)`. `Connected` carries the broker's capabilities (maximum QoS, retain available, maximum packet size) from the CONNACK; it does not imply every subscription succeeded.

### Connect

1. TLS material is loaded on the IO dispatcher. A missing password for a PFX bundle or an encrypted PEM key yields `SecretRequired`; a wrong password removes the cached secret and re-prompts with the error. Any other TLS problem ends in `Error(Tls)`.
2. If the profile has a username, its password must be in `SessionSecrets`, otherwise `SecretRequired(USERNAME_PASSWORD)`. If the broker rejects credentials on the first attempt, the cached password is dropped and the prompt shows the broker's reason.
3. The MQTT connection is created with **clean start** (MQTT 5: `cleanStart=true`, session expiry 0; MQTT 3.1.1: clean session) and keep-alive 30 s (decision D7). The attempt is bounded to 10 s (`Timeout`).

`ConnectError` turns failures into actionable text: untrusted server, hostname mismatch, client certificate rejected, refused (with reason code), unreachable host/port, timeout, TLS file errors.

### Reconnect

The app runs its own reconnect loop instead of HiveMQ's automatic reconnect (decision D8). `BackoffPolicy` doubles from 1 s up to 30 s and gives up after 10 attempts with `Error`. A loss is noticed through the client's disconnect callback; a silently dead link is noticed by keep-alive after about 45 s. The generation is kept, so the workspace survives; after reconnecting, desired subscriptions are re-sent (session-present is ignored). Retained values arrive again and count as new deliveries on the same topics — the tree does not duplicate. `IsolationIT` pauses the broker until at least two attempts have failed and checks that attempts count up one at a time with non-shrinking backoff.

### Disconnect and switch

- **Disconnect** ends the session (cancelling any pending reconnect) and returns to `Disconnected`.
- **Switch** (`switchTo`) increments the generation and emits a workspace reset *before* the replacement connection starts. The listener of every connection checks its own generation against the current one, so late callbacks from the old broker are counted as dropped and never reach the ingress queue. Connecting the same profile again keeps the generation.

## TLS material

- **PEM** (decision D3): BouncyCastle `PEMParser` reads the certificate chain and the key in PKCS#8, encrypted PKCS#8, PKCS#1 RSA, SEC1 EC or legacy encrypted PEM form.
- **PKCS#12/PFX**: opened with the session password; an alias picks one identity from a multi-identity bundle.
- The key and chain go into an in-memory PKCS12 `KeyStore` for a `SunX509` `KeyManagerFactory`. Trust is either a CA file (in-memory trust store) or `null`, meaning the JVM default trust store.
- Hostname verification is the client's default endpoint identification; `HiveMqConnectionIT` pins the mismatch error.

## Subscriptions

`SubscriptionManager` holds `SubscriptionState(spec, status)` for each desired filter: `NotSubscribed`, `Pending`, `Active(grantedQos)`, `Failed(reason)` or `Removing`. Edits in the strip apply to the running session only; they are never written back to the profile. On every new connection all desired filters are subscribed again. Broker calls are serialized, and a SUBACK is applied only if it came from the connection that is still active. When the connection goes away, every entry returns to `NotSubscribed`.

## Tests

- `ConnectionManagerTest` (fake broker): state sequence, password prompts, backoff 1 s/2 s/4 s… and give-up after 10, generation on switch, late results after a switch, old-generation messages dropped, timeouts.
- `HiveMqConnectionIT` (HiveMQ CE with mTLS): trust, hostname mismatch, foreign client certificate, unreachable port, granted QoS per filter.
- `IsolationIT`: rapid switching between two brokers, network drop and resume, broker restart during a retained burst, disconnect during reconnect.

## Related pages

- [Architecture overview](../architecture/overview.md)
- [Profiles and configuration](../configuration/profiles.md)
- [Publisher and outcomes](../publisher/publishing-and-outcomes.md)
