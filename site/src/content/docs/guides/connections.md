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

## Connection settings

**Advanced connection settings** in a profile set the keepalive (0–65,535 s), the connection timeout (1–300 s) and
automatic reconnect (1–100 attempts, delays of 1–300 s). Profiles from older versions keep the previous behavior:
keepalive 30 s, 10 s timeout, ten reconnect attempts between 1 and 30 s. When the broker chooses a different keepalive
or session expiry, the connection bar shows both values. Changes apply on the next connection.

## Sessions and subscriptions

By default the app starts clean sessions: MQTT 5 uses clean start with session expiry zero, MQTT 3.1.1 a clean
session. To keep a broker session, give an MQTT 5 profile a session expiry above zero (or turn off clean start), or
turn off clean session on MQTT 3.1.1. Then the broker queues QoS 1 and 2 messages while you are offline and delivers
them when the session resumes. With clean start on, **Connect** starts fresh and only automatic recovery resumes.

When a session resumes, subscriptions the app knows are already granted are kept, so unchanged filters are not sent
again; filters you added, changed or removed in the meantime are applied. After the app restarts it cannot know the
session's full subscription list, so it subscribes your current filters again; it never claims that unknown filters
were removed. Start fresh to discard an old broker session. The app does not resend your own publishes after a
reconnect.

Session filter edits survive reconnects unless you change the saved defaults. Use **Disconnect** to stop the
connection/reconnect cycle.

## Last Will

A profile can carry a **Last Will**: a topic, payload (Text, JSON, Hex or Base64), QoS and retain flag. The broker
publishes it when the connection ends without a normal disconnect, for example after a network failure; **Disconnect**
never triggers it. On MQTT 5 you can also set a Will delay, message expiry and the other publish properties. MQTT 3.1.1
has none of these; switching a profile to MQTT 3.1.1 asks before removing them.

## Export and import profiles

**Export profiles…** writes selected profiles to a JSON file: connection and Will settings, usernames, subscriptions
and certificate **paths**, never passwords, key contents or saved messages. **Import profiles…** previews each profile
in a file. For a profile ID you already have, choose **Keep existing**, **Replace existing** or **Import as copy**;
new profiles can be added or skipped. The result is applied to the dialog and written when you save. Importing never
connects, and a replaced profile's open connection keeps its current settings until it reconnects. Certificate and
key files must exist on this machine before you connect.

For common failures, see [troubleshooting](/guides/troubleshooting/).
