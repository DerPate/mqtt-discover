---
type: operations
title: Packaging
description: The packaging routes per platform (D16) — Compose app directory with bundled runtime and its archive, AppImage, Arch Linux package on the system Java, DEB/RPM through jpackage, per-user MSI — the single JVM option list, the runtime module set, installer version rules and the platform smoke checklist.
tags: [packaging, distribution, appimage, arch, msi, deb, rpm, jlink]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-9cb5fa1acbb83c0f52179cf9
    resource: repo://docs/release/platform-smoke.md
  - id: openwiki-source-1bd9d82ca9044e942171ad82
    resource: repo://docs/superpowers/plans/2026-11-03-mqtt-discover-master.md
  - id: openwiki-source-4b94f74949dca79d144e7d53
    resource: repo://package-arch.sh
  - id: openwiki-source-a82147171f70efb434acb0f0
    resource: repo://packaging/windows/jpackage/README.md
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Packaging

Every package starts from the Compose Desktop **app directory with a bundled runtime** (`./gradlew createDistributable`). Compose cannot cross-build, so each OS's packages are built on that OS: Linux packages on the user's machine or the OneDev Release job, Windows packages on the GitHub mirror's Windows workflow (D31, see [Versioning, release and CI](release-and-ci.md)). How to build each one is in `BUILDING.md`; the route per platform is decision D16 (evidence in `docs/evidence/packaging.md`).

| Route | Command | Output |
| --- | --- | --- |
| App directory (Linux) | `./gradlew createDistributable` | `build/compose/binaries/main/app/mqtt-discover/bin/mqtt-discover` |
| App directory (Windows) | `gradlew.bat createDistributable` | `build\compose\binaries\main\app\mqtt-discover\mqtt-discover.exe` |
| App directory archive | `./gradlew appDirArchive` | `build/release/mqtt-discover-<version>-<os>-<arch>.tar.gz` (Windows `.zip`), with `LICENSE` |
| AppImage (Linux x86_64) | `./gradlew appImage` | `build/release/mqtt-discover-<version>-x86_64.AppImage` |
| DEB and RPM | `./gradlew linuxPackages` | `build/release/*.deb`, `*.rpm` |
| Arch Linux package | `./package-arch.sh [-si]` | `build/release/mqtt-discover-*.pkg.tar.zst` |
| MSI (Windows) | `gradlew.bat windowsMsi` | `build\windows-packages\msi\*.msi`, per-user installer |

## What the app directory contains

- `lib/runtime` (Windows `runtime\`): a jlink'd JDK 25 (the Kotlin toolchain and Compose `javaHome` both use JDK 25, independent of the JDK that runs Gradle) with the modules listed in `nativeDistributions.modules(...)`: `java.instrument`, `java.management`, `java.naming`, `java.net.http` (added for the release update check's `HttpClient`, see [About dialog and release update hint](../ui/about-and-update-hint.md)), `java.prefs`, `java.sql`, `jdk.unsupported` (plus what Compose adds). No `jdk.crypto.ec`: on JDK 25 EC lives in `java.base`. When a new dependency needs another JDK module, run `./gradlew suggestRuntimeModules` and update the list — a missing module only fails at run time, which a load run with `-PappDir` catches.
- `lib/app`: the application and dependency jars, and `mqtt-discover.cfg` with the launcher options.
- JVM options come only from the `appJvmArgs` list in `build.gradle.kts`, which also feeds `./gradlew run`, the Arch launcher and the load runner, so measured and shipped settings cannot drift (decision D15): `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError --enable-native-access=ALL-UNNAMED -Djava.util.logging.manager=org.jboss.logmanager.LogManager`. `TrimNativeHeapInterval` is glibc-only and left out when building on Windows. Why each flag is there: [History, payload ledger and memory governor](../runtime/history-ledger-memory-governor.md).
- The jar carries `build-info.properties` and `third-party-licenses.json` (see [Diagnostics and logging](diagnostics-and-logging.md)) and the window icon (`icons/mqtt-discover.png`, copied from `packaging/linux/icons/` by `processResources`; without it Compose shows its own logo). The Windows exe, shortcuts and Add/Remove Programs use `packaging/windows/mqtt-discover.ico`; the DEB/RPM menu entries use the app directory's `lib/mqtt-discover.png`.
- Compose's ProGuard step in its `release` tasks is turned off: there are no rules for OSHI, HiveMQ or Netty, so shrinking failed and could break their reflection; the release tasks build the same app as `createDistributable`.

The packaged app starts on a Linux machine with no Java on `PATH` and no `JAVA_HOME`, using the bundled `libjvm.so`.

## Routes

- **AppImage.** The app directory inside an AppDir (`AppRun`, desktop file, icon, `LICENSE`), packed with host `mksquashfs` (zstd, memory capped at 256 MB for CI containers) behind the AppImage type-2 runtime. The runtime is downloaded from a pinned URL and checked against a pinned SHA-256, or taken from `-PappImageRuntime=<file>` (the CI image does this, so release builds need no network); update URL and hash together.
- **DEB/RPM.** jpackage packs the existing app directory for `/opt/mqtt-discover`, with a menu entry, icon and `LICENSE`, using the templates in `packaging/linux/jpackage/` (dependencies jpackage cannot detect on the Ubuntu-based CI image, a menu entry whose failure must not fail the package). Compose's own `packageDeb`/`packageRpm` are not used. Needs `dpkg-deb` and `fakeroot`, or `rpmbuild`.
- **Arch Linux.** `packaging/arch/PKGBUILD` clones this repository, so `./package-arch.sh` packages the **committed HEAD**, not the working tree (it warns about uncommitted changes, holds a lock, and restores the `pkgver=` line makepkg rewrites). The package never bundles a Java runtime: it depends on the system `java-runtime>=25`, installs the jars from `stageJars` under `/usr/share/java/mqtt-discover`, Skiko's native library under `/usr/lib/mqtt-discover`, and a `/usr/bin/mqtt-discover` launcher generated from `appJvmArgs` that falls back to the newest installed JDK ≥ 25 when `archlinux-java` points at an older one. License `BSD-3-Clause`, installed to `/usr/share/licenses/mqtt-discover/` (D21).
- **Desktop entries.** OpenJDK sets the window's `WM_CLASS` to `app-mqttdiscover-MainKt`; the Arch, AppImage and (through an overridden jpackage template in `packaging/linux/jpackage/`) DEB/RPM desktop entries carry a matching `StartupWMClass`, so GNOME's dock shows the app icon.
- **MSI.** Built by the `windowsMsi` task, which runs jpackage over the existing app directory with WiX 3.11 from Compose's `unzipWix`. Compose's `packageMsi`/`packageReleaseMsi` are blocked with an error, because they clear the `--resource-dir` that holds the WiX template overrides in `packaging/windows/jpackage/` (D46): those let an upgrade find the older product's per-user install folder and install into it without the "folder not empty" warning, while a fresh install into an unrelated non-empty folder still asks. Per-user install (no administrator rights, `%LOCALAPPDATA%\mqtt-discover`), folder chooser, vendor "MQTT Discover", a fixed upgrade UUID (`D91ACF02-…`) so a newer MSI upgrades in place, start menu group and shortcut, and the app icon. After a JDK toolchain update the templates must be re-extracted and diffed (`packaging/windows/jpackage/README.md`). See [Windows](windows.md).

Installers accept only numeric versions, so they get the version core of `gradle.properties` without pre-release or build metadata; the build fails early when the version isn't Semantic Versioning or breaks the MSI limits (MAJOR and MINOR ≤ 255, PATCH ≤ 65535).

## Platform smoke checklist

`docs/release/platform-smoke.md` lists the §17 platform checks, run on the packaged app of each OS (not `./gradlew run`) and recorded per OS with dates: packaged launch without Java, native file dialogs for certificates (paths with spaces and non-ASCII characters), PFX password prompt, clipboard, publishing, configuration and log paths, an unwritable log directory, HiDPI at 150 % and 200 % (Windows), and a restart that restores profiles and window size but no history. A second table holds the MSI upgrade checks: U1 upgrades over the released 0.2.0 and 0.3.0 MSIs (default and custom folder, in a disposable account, with a candidate version above 0.3.0 because jpackage derives the ProductCode from name and version) and U2 checks that a fresh install into an unrelated non-empty folder still asks. Most rows, including U1 and U2, are still open for the user.

## Related pages

- [Versioning, release and CI](release-and-ci.md)
- [Windows](windows.md)
- [Load harness and release gates](load-harness-and-release-gates.md)
- [Quickstart](../quickstart.md)
