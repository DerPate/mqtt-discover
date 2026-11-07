# Building MQTT Discover

How to build, run, test and package the app on Linux and Windows. Background for the packaging choices is in `docs/evidence/packaging.md` (decision D16) and for versioning in `docs/release/README.md` (D17).

## Prerequisites

| What | Needed for | Notes |
| --- | --- | --- |
| JDK 25 | everything | The build uses a Gradle toolchain (`jvmToolchain(25)`) with no download resolver: a JDK 25 must be installed where Gradle finds it (`/usr/lib/jvm/…`, `JAVA_HOME`, SDKMAN, …). Arch: `jdk25-openjdk`; Windows: e.g. Eclipse Adoptium 25. Gradle itself runs on any JDK ≥ 17: compiling, tests, `run`, jlink and jpackage all take the toolchain JDK, so `JAVA_HOME` may point at an older one. |
| Gradle | — | Use the wrapper (`./gradlew`, Windows `gradlew.bat`); it pins Gradle 9.8.2. |
| git | build info | The commit goes into the build; outside a git checkout it is recorded as `unknown`. |
| Docker | `integrationTest`, load runs | Testcontainers starts `hivemq/hivemq-ce` with mTLS. |
| `mksquashfs` (squashfs-tools) | `appImage` | Linux only. |
| `makepkg` | Arch package | Arch Linux only. |
| — | `packageMsi` | Windows only. No WiX install needed: the Compose plugin downloads WiX 3.11 into the build (`downloadWix`, `unzipWix`) and hands it to jpackage. |
| `dpkg-deb` / `rpmbuild` | `packageDeb` / `packageRpm` | Untested so far. |

Compose Desktop cannot cross-build: Windows artifacts are built on Windows, Linux artifacts on Linux.

## Version

The version is set in exactly one place, `version=` in `gradle.properties`. It must be a Semantic Version, `MAJOR.MINOR.PATCH[-PRE][+BUILD]` with MAJOR, MINOR ≤ 255 and PATCH ≤ 65535 (the MSI rule); the build stops with an error otherwise. Installers get only the numeric core (see `docs/release/README.md`). Every build writes `app/mqttdiscover/build-info.properties` into the jar (`generateBuildInfo`): version, commit (`-dirty` if tracked files had uncommitted changes), commit date and HiveMQ client version. It also puts `app/mqttdiscover/third-party-licenses.json` there (`thirdPartyLicenses`, from the `app.cash.licensee` report of the runtime dependencies), which the About dialog's license window reads. The app reads it as `BuildInfo`, and the diagnostics report records it.

## Build and run from source

```
./gradlew run          # starts the app with the shipped JVM options
./gradlew jar          # build/libs/mqtt-discover-<version>.jar (app classes only)
```

JVM options live in one list, `appJvmArgs` in `build.gradle.kts` (D15: `-Xmx2g`, generational ZGC, `SoftMaxHeapSize=1g`, native heap trim, …). `run`, every distributable, the Arch launcher and the load runner take them from there; change them only there.

Useful system properties: `-Dmqttdiscover.report=<file>` writes a JSON diagnostics report, `-Dmqttdiscover.autoconnect=true` connects the last active profile on start.

## Tests

```
./gradlew check              # formatting (Spotless/ktlint), static analysis (detekt) and unit tests
./gradlew spotlessApply      # fix formatting
./gradlew test               # unit and Compose UI tests (no Docker)
./gradlew integrationTest    # tests tagged "integration": HiveMQ CE in Docker, mTLS
```

Load scenarios and the payload viewer memory probe are described in `docs/evidence/README.md`:

```
./gradlew loadNormal -Pduration=PT2M      # also loadBurst, loadLarge, loadCardinality
./gradlew loadBurst -PappDir              # same, against the packaged app directory instead of the classpath
./gradlew viewerProbe -Pvariant=styled    # off-screen scroll of a 25 MB JSON, prints peak RSS
```

## Packaging

All release artifacts land in `build/release/`.

| Artifact | Platform | Command | Output |
| --- | --- | --- | --- |
| App directory | Linux, Windows | `./gradlew createDistributable` | `build/compose/binaries/main/app/mqtt-discover/` — app jars, a bundled jlink'd JDK 25 (`lib/runtime`; Windows `runtime\`), launcher `bin/mqtt-discover` (Windows `mqtt-discover.exe` next to `app\` and `runtime\`). Run it with `./gradlew runDistributable`. |
| App directory archive | Linux, Windows | `./gradlew appDirArchive` | `mqtt-discover-<version>-linux-x64.tar.gz` / `…-windows-x64.zip`, the app directory plus `mqtt-discover/LICENSE` |
| AppImage | Linux x86_64 | `./gradlew appImage` | `mqtt-discover-<version>-x86_64.AppImage` |
| Arch package | Arch Linux | `./package-arch.sh` (add `-si` to install) | `mqtt-discover-<version>.r<N>.g<hash>-1-x86_64.pkg.tar.zst` |
| MSI | Windows | `gradlew.bat packageMsi` | `build\compose\binaries\main\msi\mqtt-discover-<version>.msi`, per-user install (D16) |

### App directory

The base of the Linux and Windows artifacts. `createDistributable` copies the jars, unpacks Skiko's native library next to them, writes `lib/app/mqtt-discover.cfg` (Windows `app\mqtt-discover.cfg`) with `appJvmArgs`, and builds a minimal runtime with jlink from the modules listed in `nativeDistributions.modules(...)`. After adding a dependency that needs another JDK module, run `./gradlew suggestRuntimeModules` and update that list; a missing module shows up only at run time as `ClassNotFoundException`. The app directory needs no installed Java.

### AppImage

`appImage` puts the app directory and the project `LICENSE` into an AppDir together with `AppRun`, the desktop entry and the icon from `packaging/linux/`, packs it with the host's `mksquashfs` (zstd), and prepends the AppImage type-2 runtime. The build downloads that runtime from a pinned release (`AppImage/type2-runtime` 20251108) and checks its SHA-256; it is embedded, not executed during the build. To bump it, change `appImageRuntimeUrl` and `appImageRuntimeSha256` in `build.gradle.kts`.

Running it needs FUSE; without FUSE use `./mqtt-discover-<version>-x86_64.AppImage --appimage-extract-and-run`.

### Arch Linux package

`packaging/arch/PKGBUILD` follows the Arch Java guidelines: it depends on the system `java-runtime>=25` instead of bundling one. It clones the **committed** HEAD of this repository (uncommitted changes are not packaged), runs `./gradlew stageArch`, and installs:

- jars to `/usr/share/java/mqtt-discover/`
- Skiko's native library to `/usr/lib/mqtt-discover/`
- the launcher to `/usr/bin/mqtt-discover`, generated from `appJvmArgs`; it uses `/usr/bin/java` (`archlinux-java`) and falls back to the newest installed Java ≥ 25 when the default is older
- the desktop entry and icons from `packaging/linux/`

`pkgver` is derived from `gradle.properties` plus commit count and hash. `./package-arch.sh` runs makepkg in `packaging/arch`, passes its options through (`-si` installs), warns when there are uncommitted changes (they are not packaged), puts back the `pkgver=` line makepkg rewrites, and copies the package to `build/release/`. Plain `cd packaging/arch && makepkg` works too; then don't commit the rewritten `pkgver=` line.

### Windows

```
gradlew.bat createDistributable
gradlew.bat appDirArchive
gradlew.bat packageMsi
```

The MSI installs per user without administrator rights into `%LOCALAPPDATA%\mqtt-discover`, with a Start menu entry and a desktop shortcut. Its `upgradeUuid` in `build.gradle.kts` is fixed for the life of the product: a new MSI with the same value upgrades the installed one in place, so never change it. Vendor is "MQTT Discover" (D16).

`appJvmArgs` depends on the build OS (Compose cannot cross-build): `-XX:TrimNativeHeapInterval` is left out on Windows, where the JVM does not support native heap trimming and would print a warning (D15).

## Build outputs

| Path | Contents |
| --- | --- |
| `build/libs/` | app jar |
| `build/compose/binaries/main/app/` | app directory (`createDistributable`) |
| `build/package/jars/` | app jar plus runtime dependencies (`stageJars`) |
| `build/package/arch/` | Arch package input (`stageArch`) |
| `build/appimage/` | AppDir and the downloaded AppImage runtime |
| `build/release/` | release artifacts |
| `build/loadtest/<scenario>-<timestamp>/` | load run records |

## Releasing

Version bump, gates, tag and per-OS builds are described in `docs/release/README.md`.
