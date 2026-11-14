---
title: Connections & security
description: Configure broker profiles, MQTT versions, TCP or WebSocket transport, TLS trust, and client certificates.
---

Each saved profile describes one broker connection. Only one environment is active at a time.
The app uses the selected transport, MQTT version, and security mode; it does not silently fall back to another choice.

## Transport and ports

| Transport | Security | Default port |
| --- | --- | --- |
| TCP | None | 1883 |
| TCP | TLS or mTLS | 8883 |
| WebSocket | None | 8080 |
| WebSocket | TLS or mTLS | 8443 |

These are app defaults, not a discovery mechanism. Use the port your broker is configured to serve.
WebSocket connections also need the correct server path; the default is `/mqtt`.
Enter a hostname in **Broker host**, with the port and WebSocket path in their separate fields.

An HTTP service is not necessarily an MQTT-over-WebSocket endpoint. If the connection reports an HTTP
response instead of opening a WebSocket, check both the port and path.

## MQTT version

Choose **MQTT 5** when your broker supports it. Use **MQTT 3.1.1** when that is what your broker requires.
The app does not downgrade automatically. MQTT 5 publish properties are unavailable on MQTT 3.1.1 connections.

## Security modes

### None

No TLS encryption or certificate verification is used. Use this only where it fits your broker and network.
A plain connection to a remote address is marked **Connected (unencrypted)** in amber.

### TLS

The app verifies the broker's certificate and hostname. Choose the system trust store or provide a CA file
for your broker's certificate chain. A client certificate is not sent in this mode.

The hostname must match the broker certificate. Connecting by IP address can fail if the certificate
only names the broker's DNS hostname.

### mTLS

The app verifies the broker and also presents a client identity. Configure server trust as for TLS, then select either:

- **PEM files:** a client certificate or certificate chain and its private key.
- **PFX / PKCS#12:** a bundle file, with an alias if needed to select the correct identity.

PEM keys can be PKCS#8, PKCS#1 or SEC1, including supported encrypted PEM files.
If a bundle contains multiple identities, select the correct alias.

## Usernames, passwords and files

A profile can include an optional username. When a password or key/bundle password is needed, the app asks for it for
the session. Profile files store connection settings and certificate/key **paths**, not passwords or key material.
Keep the referenced files available on the machine where you run the app.

## Subscriptions and reconnects

Selecting a profile loads its saved subscription defaults. Session filter edits survive reconnects
unless you change the saved defaults. Changes saved while connected apply on the next explicit
connection; automatic recovery resends the current session list.

The app starts clean sessions:
MQTT 5 uses clean start with session expiry zero, and MQTT 3.1.1 uses a clean session.
It resends the current desired subscriptions instead of relying on the broker to resume an old session.

After a connection loss, the app retries with increasing delays, up to ten attempts.
Use **Disconnect** to stop the connection/reconnect cycle.
Changes to a connected profile's settings apply on the next connection.

For common failures, see [troubleshooting](/guides/troubleshooting/).
