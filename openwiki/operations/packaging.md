---
type: operations
title: Packaging
description: How the Linux and Windows app images are built with Compose Desktop createDistributable, which runtime modules and JVM options they bundle, and the platform smoke checklist each release build goes through.
tags: [packaging, release, compose-desktop, jlink, windows, linux]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-9cb5fa1acbb83c0f52179cf9
    resource: repo://docs/release/platform-smoke.md
  - id: openwiki-source-5428bbda3c55e6580e8107b1
    resource: repo://docs/superpowers/plans/2026-11-03-mqtt-explorer-master.md
generated: { by: "claude-code", at: "2026-11-04T09:08:33.213Z" }
verified:
  - by: openwiki/0.7.2
    at: 2026-11-04T10:37:29.057Z
---

# Packaging

Release artifacts are Compose Desktop **app images with a bundled runtime**, built and tested on their target OS (decision D12, spec §16). Installer formats stay open; `targetFormats(Deb, Msi)` is configured, but the release candidate is the `createDistributable` image.

| OS | Command | Output |
| --- | --- | --- |
| Linux | `./gradlew createDistributable` | `build/compose/binaries/main/app/mqtt-explorer/bin/mqtt-explorer` |
| Windows | `gradlew.bat createDistributable` | `build\compose\binaries\main\app\mqtt-explorer\mqtt-explorer.exe` |

Compose cannot cross-build: each image must be produced on its own OS.

## What the image contains

- `lib/runtime`: a jlink'd JDK 25 (`kotlin { jvmToolchain(25) }`) with the modules from `./gradlew suggestRuntimeModules`: `java.instrument`, `java.management`, `java.naming`, `java.prefs`, `java.sql`, `jdk.unsupported` (plus `java.base`/`java.desktop` that Compose adds). No `jdk.crypto.ec`: on JDK 25 EC lives in `java.base`.
- `lib/app`: the application and dependency jars, and `mqtt-explorer.cfg` with the launcher options.
- JVM options come from the single `appJvmArgs` list in `build.gradle.kts`, which also feeds `./gradlew run` and the load runner, so measured settings and shipped settings cannot drift: `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError -Djava.util.logging.manager=org.jboss.logmanager.LogManager` (decision D15; why each flag is there: [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md)). `TrimNativeHeapInterval` only has an effect on Linux (glibc).

The packaged app starts on a Linux machine with no Java on `PATH` and no `JAVA_HOME`, using `lib/runtime/lib/server/libjvm.so`.

## Platform smoke checklist

`docs/release/platform-smoke.md` lists the §17 platform checks, to be run on the release build of each OS: packaged launch without Java, native file dialogs for certificates (paths with spaces and non-ASCII characters), PFX password prompt, clipboard, publishing, configuration and log paths, an unwritable log directory, HiDPI at 150 % and 200 % (Windows), and a restart that restores profiles but no history.

## Open: choice of packaging route

The master plan backlog has a follow-up that compares the Compose native distribution used today, plain `jpackage` with a self-built `jlink` runtime, and an Arch Linux package that depends on the system `java-runtime` (jars under `/usr/share/java`, a launcher script carrying the D15 options). Until that lands, the Compose route above is the only supported build.

## Related pages

- [Load harness and release gates](load-harness-and-release-gates.md)
- [Quickstart](../quickstart.md)
