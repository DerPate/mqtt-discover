# MQTT Discover

A desktop client for inspecting and publishing MQTT traffic on HiveMQ brokers. Built with Kotlin, Compose Desktop and the HiveMQ MQTT Client, for Linux and Windows.

It is meant to stay responsive during retained-message bursts (2,000+ messages/s after subscribing) and while viewing large payloads (up to 25 MB), all within a 4 GB memory ceiling.

## Features

- Saved environment profiles, opened side by side in workspace tabs (up to four). Each tab has its own connection, topic tree, history and draft; tabs you leave keep receiving.
- Per-profile transport (TCP or WebSocket) and security: none, TLS (broker certificate and host name verified), or mTLS with PEM key/certificate pairs or PFX/PKCS#12 bundles. There is no fallback between modes, and an unencrypted connection to a remote host shows "Connected (unencrypted)" in amber.
- MQTT 5, with MQTT 3.1.1 as a per-profile fallback (no silent downgrade).
- Per-profile keepalive, connection timeout, reconnect behavior, clean start/session expiry (persistent sessions) and an optional Last Will.
- Export selected profiles to a file and import them with a preview (keep, replace or import as copy).
- Editable subscription patterns; a resumed broker session keeps unchanged subscriptions.
- A virtualized topic tree with search over observed topics, subtree counters, last activity and payload previews.
- A short, bounded message history per topic. A selected message stays fixed while newer ones arrive; Changes compares it with the previous message or a chosen base.
- Payloads as formatted JSON, raw text, Hex or Base64, with search in text views. Payloads above 1 MB are view-only. Save a received payload's original bytes to a file.
- A publisher that can start from any received message, a file, a recent send or a saved message. It edits payloads as JSON, text, Hex or Base64 and supports MQTT 5 properties, zero-byte payloads and clearing retained messages.
- JSON Lines export of a topic's or a subtree's history.

## Status

Version `0.1.1` is released (tags `v0.1.0`, `v0.1.1`). The everyday tools and workspace tabs described above are implemented on `feat/everyday-workspaces` and not yet released; their measured limits are in [docs/evidence/2026-12-05-workspaces](docs/evidence/2026-12-05-workspaces/README.md). Manual Linux and Windows checks of the packaged apps are still open. See the status board in the [master plan](docs/superpowers/plans/2026-11-03-mqtt-discover-master.md).

## Download

Releases are on [GitHub Releases](https://github.com/DerPate/mqtt-discover/releases) (Linux and Windows, with `SHA256SUMS` and `SHA256SUMS-windows`). The Linux files are also on the OneDev [downloads page](https://git.dominikbreu.dev/mqtt-discover/~sites/public/).

| File | For |
| --- | --- |
| `mqtt-discover-<version>.msi` | Windows x64 installer, per user, no administrator rights; with its own Java runtime |
| `mqtt-discover-<version>-windows-x64.zip` | Windows x64, portable app directory with its own Java runtime |
| `mqtt-discover-<version>-x86_64.AppImage` | Linux x86_64, portable single file with its own Java runtime |
| `mqtt-discover-<version>-linux-x64.tar.gz` | Linux x86_64, portable app directory with its own Java runtime |
| `mqtt-discover_<version>-1_amd64.deb` | Debian, Ubuntu; installs to `/opt/mqtt-discover` with its own Java runtime |
| `mqtt-discover-<version>-1.x86_64.rpm` | Fedora, RHEL, openSUSE; installs to `/opt/mqtt-discover` with its own Java runtime |
| `mqtt-discover-<version>.r<N>.g<hash>-1-x86_64.pkg.tar.zst` | Arch Linux; uses the system Java 25 (`jre25-openjdk` or `jdk25-openjdk`) |

The Windows files are not code-signed yet, so SmartScreen warns on first start.

## Repository

Development happens on OneDev (`git.dominikbreu.dev/mqtt-discover`). The [GitHub repository](https://github.com/DerPate/mqtt-discover) is a read-only mirror of `main` and the release tags: please don't open pull requests there.

## Quick start

Requires JDK 25. Docker is only needed for the integration tests and load runs.

```
./gradlew run                # start the app
./gradlew check              # ktlint, detekt, unit tests
./gradlew integrationTest    # HiveMQ CE (TCP, TLS, mTLS, WebSocket) via Testcontainers
```

Packaging (app directory, AppImage, DEB, RPM, Arch package, MSI) is covered in [BUILDING.md](BUILDING.md).

## Documentation

The public website source is in [`site/`](site/README.md): an Astro homepage, downloads,
release notes and Starlight Markdown guides. Build and preview it separately from the
desktop app; the intended address is `mqtt-discover.dominikbreu.dev`.

| Document | Contents |
| --- | --- |
| [mqtt-discover-design-spec.md](mqtt-discover-design-spec.md) | Functional, design and technical specification |
| [mockup/layout-mockup.html](mockup/layout-mockup.html) | Agreed UI layout |
| [Master plan](docs/superpowers/plans/2026-11-03-mqtt-discover-master.md) | Status board, decision log (D1–D37), backlog |
| [BUILDING.md](BUILDING.md) | Build, run, test, package |
| [CODING_STANDARDS.md](CODING_STANDARDS.md) | Code conventions, formatting, static analysis |
| [CHANGELOG.md](CHANGELOG.md) | Changes per version, and what is not released yet |
| [docs/release/README.md](docs/release/README.md) | Versioning and release process |
| [docs/evidence/](docs/evidence/README.md) | Load scenarios, measurements, release gates |
| [AGENTS.md](AGENTS.md) | Working rules for coding agents |

## License

BSD 3-Clause, see [LICENSE](LICENSE). Third-party licenses are listed in the app (About → All third-party licenses…).
