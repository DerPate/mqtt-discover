---
title: Guides
description: Install MQTT Discover, connect to a broker, inspect traffic, and publish messages.
---

MQTT Discover is a desktop client for inspecting and publishing MQTT messages on Linux and Windows.
It uses one active connection profile at a time, with a topic tree on the left and inspection and publishing on the right.

## Start here

1. [Install the app and make your first connection](/guides/getting-started/).
2. [Choose the right transport and security settings](/guides/connections/).
3. [Explore topics and inspect messages](/guides/topics-and-messages/).
4. [Publish a message or clear a retained value](/guides/publishing/).
5. [Open several profiles side by side](/guides/workspaces/).

If something goes wrong, start with [troubleshooting](/guides/troubleshooting/).

## What you need

- An MQTT broker address and permission to connect to it.
- The broker's protocol, transport, port, and security settings.
- Credentials or certificate files if your broker requires them.

Generic Linux packages include a Java runtime. The Arch package uses system Java 25.
Building the application from source requires JDK 25.

## Downloads and source

[Choose a package](/downloads/) or browse the [source repository](https://git.dominikbreu.dev/mqtt-discover).
[Release notes](/releases/) document changes as notes are published.
