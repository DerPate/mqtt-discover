---
title: Troubleshooting
description: Diagnose broker connection failures, WebSocket paths, certificate problems, empty topics, and local limits.
---

Start with the error in the connection bar or beside the subscription. Check the selected profile and its actual broker
settings before changing the configuration.

## Connection refused or timed out

- Check the hostname, port and network route to the broker.
- Confirm that the broker serves the chosen transport on that port.
- Check whether the broker expects TLS or a client certificate.
- Choose the MQTT version the broker accepts; the app does not silently downgrade.

## WebSocket handshake rejected

An HTTP response such as 404 means the server did not open the requested WebSocket.
Check the WebSocket listener port and path. The app defaults to `/mqtt`, but the server can use another path.
A normal HTTP endpoint on the same machine is not an MQTT WebSocket listener.

## Certificate or identity errors

For TLS and mTLS, the broker certificate must be trusted and match the hostname you entered.
Use the correct CA chain or system trust store. For mTLS, also check:

- The client certificate and private key belong together.
- The certificate/key or bundle paths are readable on this machine.
- An encrypted key or bundle password is correct for this session.
- The selected bundle alias identifies the intended client certificate.

TLS without mTLS does not send a client certificate, even if another profile uses one.

## Connected, but the tree is empty

Check that your filter was accepted and matches the expected topics. The broker must allow the subscription.
If there are no retained messages, the app needs a matching new publish before it can show a topic.

Selecting a profile loads its saved subscription defaults. Session filter edits survive reconnects
unless you change those saved defaults; automatic recovery resends the current list. Strip edits
are not automatically saved into the profile. See [subscriptions and reconnects](/guides/connections/#subscriptions-and-reconnects).

## Message counts or payloads are incomplete

Read the banners and status strip. Topic capacity, ingress loss and memory limits can affect what is kept locally.
An untracked topic or a payload marked as not retained is not evidence that the broker discarded the original message.

Large payloads are view-only. A rejected draft edit leaves the previous draft intact rather than truncating it.

## Application details and logs

Open the **About** dialog with the information button in the connection bar. It shows version and commit details,
runtime information and the application's folders. Use **Copy** to collect these details as text when reporting an issue.

Logs rotate in the app's log folder; use **Open folder** in About to locate it on your platform.
Before sharing diagnostics, review them for identifying details such as broker addresses, topic names and file paths.

Report the action, expected result, actual result and the relevant error through the
[source project](https://git.dominikbreu.dev/mqtt-discover).
