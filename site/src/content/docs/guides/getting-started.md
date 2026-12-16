---
title: Getting started
description: Install MQTT Discover and go from a broker profile to your first received and published message.
---

This guide assumes you already have access to an MQTT broker. MQTT Discover is a client; it does not start a broker for you.

## Install on Linux

[Download a package](/downloads/) for your distribution. The commands below use `VERSION` as a placeholder:
replace the example filename with the exact file you downloaded.

### AppImage

Make the AppImage executable and launch it:

```sh
chmod +x mqtt-discover-VERSION-x86_64.AppImage
./mqtt-discover-VERSION-x86_64.AppImage
```

The AppImage includes Java. If your distribution cannot mount AppImages, use the portable archive instead.

### Debian or Ubuntu

Install the downloaded DEB with your package manager:

```sh
sudo apt install ./mqtt-discover_VERSION-1_amd64.deb
```

Launch MQTT Discover from the desktop menu. The package includes Java.

### Fedora and other RPM-based distributions

On Fedora, install the downloaded RPM:

```sh
sudo dnf install ./mqtt-discover-VERSION-1.x86_64.rpm
```

On openSUSE, use `sudo zypper install ./<downloaded-file>.rpm` instead. The package includes Java.

### Arch Linux

The Arch package uses system Java 25. Install an appropriate runtime such as `jre25-openjdk`
or `jdk25-openjdk`, then install the downloaded package:

```sh
sudo pacman -U ./mqtt-discover-VERSION.rN.gHASH-1-x86_64.pkg.tar.zst
```

Use the complete downloaded filename, including its revision and commit suffix.

### Portable archive

Extract the archive and run its launcher:

```sh
tar -xzf mqtt-discover-VERSION-linux-x64.tar.gz
./mqtt-discover/bin/mqtt-discover
```

The extracted directory contains its own Java runtime. Keep the directory together.

### Verify a download

Download the matching `SHA256SUMS` from the same [download directory](https://git.dominikbreu.dev/mqtt-discover/~sites/public/)
and place it beside the downloaded package. On Linux:

```sh
sha256sum --check --ignore-missing SHA256SUMS
```

The package you downloaded must report `OK`. The checksum file describes the currently published files,
so fetch the package and checksum file from the same Release run.

## Build on Windows

When a release lists Windows files, [download the MSI or the portable ZIP](/downloads/) instead.
To build a portable ZIP or per-user MSI yourself, use a Windows machine with JDK 25 and a checkout of the source repository.

From the repository root in PowerShell:

```powershell
.\gradlew.bat test
.\gradlew.bat appDirArchive
# Or build the per-user installer:
.\gradlew.bat windowsMsi
```

The portable ZIP is written under `build\release\`. The MSI is written under `build\windows-packages\msi\`;
see [BUILDING.md](https://git.dominikbreu.dev/mqtt-discover/~files/main/BUILDING.md) for all output paths.
Compose cannot build Windows packages on Linux.

## Create a profile

1. Open **Edit profiles…** in the connection bar.
2. Add a profile and give it a recognizable name.
3. Enter the **Broker host**, **Port**, and a **Client ID** that identifies this client.
4. Choose **MQTT 5** or **MQTT 3.1.1** to match your broker.
5. Select **TCP** or **WebSocket** and the required security mode.
6. Add the broker's username, trust settings, or client identity if required, then save.

For a broker running locally without TLS, a typical starting point is host `localhost`, port `1883`,
transport **TCP**, and security **None**. Use your broker's actual settings.
For remote brokers, follow the [connection and security guide](/guides/connections/).

Select the profile and press **Connect**. Passwords are requested for the session when needed.
The connection bar reports the connection state and errors.

## Subscribe to messages

In the **Subscriptions** strip, enter a filter such as `sensors/#`, choose QoS, and press **Subscribe**.
The broker must allow your client to subscribe to that filter.

- `sensors/#` includes the `sensors` topic and all levels beneath it.
- `sensors/+/temperature` matches one topic level between `sensors` and `temperature`.

Expand the topic tree and select a topic to inspect its messages.
If the broker has no retained messages and nobody is publishing, the topic tree can stay empty.

## Publish a first message

Open **Publish**, enter an exact topic you are allowed to write to, and enter a small payload:

```json
{
  "temperature": 21.4,
  "unit": "C"
}
```

For example, a local test broker might allow `sensors/demo/temperature`. Choose QoS, leave **Retain**
off unless you want the broker to keep the value, check the target environment, then press **Send**.
If your subscription matches the topic and the broker allows delivery, the message appears in the tree.

Read [publishing](/guides/publishing/) before using retained messages or MQTT 5 properties.
