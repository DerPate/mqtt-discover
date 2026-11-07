# Packaging exploration (master plan backlog, 2026-11-04)

Machine: Intel Core Ultra 7 155H, 64 GB, Arch Linux, kernel 7.2.14, OpenJDK 25.0.5 (Arch `jdk25-openjdk`). App version 0.1.0, commit range on branch `backlog-slice4-cleanup`. Windows: not run (needs the user's machine).

Start-up is measured from process launch to the autoconnect log line "Connecting to …", which the UI issues after its first composition (`-Dmqttexplorer.autoconnect=true`, the profile of a load run, fresh `XDG_STATE_HOME`). Three runs each, warm page cache. RSS is taken at that moment.

## Linux candidates

| Route | Build | On disk | Download (zstd -19) | Start-up (3 runs) | RSS at UI | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| A. Compose `createDistributable` app directory (current; jars + bundled jlink runtime, not an AppImage) | `./gradlew createDistributable` | 168 MB (runtime 82 MB, jars + Skiko 84 MB) | 83 MB | 3.29 / 2.55 / 2.67 s | 368–393 MB | Extracts Skiko's native library into the image and sets `skiko.library.path` and `compose.application.resources.dir`; one `appJvmArgs` list feeds the `.cfg` |
| A′. Compose release build (ProGuard) | `./gradlew createReleaseDistributable` | — | — | — | — | Fails out of the box: 1,102 unresolved references (Netty optional codecs/SSL engines 700+, jboss-logging optional providers 79, HiveMQ websocket/proxy, Jackson-Kotlin, SmallRye). Needs a maintained keep/dontwarn list over reflective and service-loaded code (HiveMQ/Dagger, BouncyCastle, LogManager) for a few tens of MB of jars. Rejected |
| A″. Compose `packageDeb` / `packageRpm` | `./gradlew packageDeb` | — | — | — | — | Not testable here: jpackage needs `dpkg-deb` / `rpmbuild`, which this Arch machine does not have |
| B. Plain `jlink` + `jpackage --type app-image` | by hand (below) | 121 MB (runtime 52 MB with `--strip-debug --compress=zip-6`) | 97 MB | 2.45 / 2.44 / 2.60 s | 367–386 MB | Smaller on disk, larger to download (zip-6 modules do not recompress). Without Compose's extraction step Skiko unpacks into each user's `~/.skiko`; we would have to replicate that, the resources directory and the jar hashing in our own Gradle task |
| C. Arch package, system `java-runtime>=25` | `cd packaging/arch && makepkg -si` | 93 MB (+ shared system JRE) | 76 MB `.pkg.tar.zst` | 3.14 / 2.89 / 2.62 s | 344–355 MB | Follows the Arch Java guidelines: jars in `/usr/share/java/mqtt-explorer/`, generated launcher in `/usr/bin` calling `/usr/bin/java -cp`, Skiko in `/usr/lib/mqtt-explorer` (verified in `/proc/<pid>/maps`; `~/.skiko` untouched), desktop entry. JVM: `/usr/lib/jvm/java-25-openjdk/bin/java` |

| D. AppImage (type 2) of the Compose app directory | `./gradlew appImage` | single file | 91 MB `.AppImage` (squashfs zstd) | FUSE: 3.90 / 2.64 / 3.03 s; `--appimage-extract-and-run`: 2.38 / 2.16 / 2.33 s | 384–405 MB | AppDir = Compose app directory + `AppRun` + desktop entry + icon; runtime `AppImage/type2-runtime` release `20251108` (static, pinned by SHA-256, downloaded by the build, not executed on the build host); squashfs built with the host's `mksquashfs`. No `appimagetool` needed. Runs from the read-only mount, bundled runtime and Skiko inside. First FUSE run is slower (cold squashfs) |

Start-up differences (±0.4 s) are within the run-to-run spread; no route is meaningfully faster.

Route B commands:

```
jlink --add-modules java.base,java.desktop,java.instrument,java.management,java.naming,java.prefs,java.sql,jdk.unsupported,java.logging \
  --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output runtime
jpackage --type app-image --name mqtt-explorer --app-version 0.1.0 --input build/package/jars \
  --main-jar mqtt-explorer-0.1.0.jar --main-class app.mqttexplorer.MainKt --runtime-image runtime \
  --java-options -Xmx2g --java-options -XX:+UseZGC …   # one --java-options per appJvmArgs entry
```

## Arch package details

- `./gradlew stageArch` writes `build/package/arch/{jars,native,bin}`; the launcher is generated from `appJvmArgs` (D15) plus `-Dskiko.library.path=/usr/lib/mqtt-explorer`, so the shipped options cannot drift from the measured ones.
- `/usr/bin/java` follows `archlinux-java`. When that default is older than 25 the launcher takes the newest installed `/usr/lib/jvm/java-NN-openjdk` with NN ≥ 25 (checked against a fake `/usr/lib/jvm`: default 21 → java-27; default 27 → `/usr/bin/java`). This deviates from the guideline's plain `exec /usr/bin/java`, because `java-runtime>=25` can be satisfied while the default points elsewhere.
- `arch=('x86_64')` only: the build pulls Skiko's `linux-x64` runtime (`compose.desktop.currentOs`). aarch64 needs a build on aarch64 or the `linux_arm64` Compose artifact.
- makepkg strips `libskiko-linux-x64.so` (29.6 → 27 MB); the stripped library loads and renders.
- No icon: the project has none yet; the Compose image currently shows Compose's default icon.

## AppImage details

- The AppImage contains the same Compose app directory as route A (bundled JDK 25 runtime, `.cfg` with D15's options), so it needs no Java on the host and behaves like the tar.gz; it adds single-file distribution and an embedded desktop entry and icon.
- Host requirements: FUSE (`fusermount`/`fusermount3`) to mount; without it, `./mqtt-explorer-X.Y.Z-x86_64.AppImage --appimage-extract-and-run` unpacks to `/tmp/appimage_extracted_<hash>` and runs from there.
- x86_64 only (the runtime and Skiko's native library are per architecture).
- Not done: AppStream metadata (`usr/share/metainfo`), update information (zsync) and signing. The icon is a placeholder (`packaging/linux/icons/`), also used by the Arch package.

## Windows

Run 2026-11-07 on the user's machine: Windows 11 Pro, Intel Core i7-13700HX, 32 GB, Eclipse Adoptium JDK 25.0.5, Docker Desktop 29.9.2.

- `createDistributable` and `appDirArchive` work; the app directory is `mqtt-discover.exe`, `app\` (jars, `mqtt-discover.cfg`) and `runtime\` (jlink'd JDK). Zip: `build\release\mqtt-discover-0.1.0-windows-x64.zip`, 90 MB.
- `packageMsi` needs no installed WiX: the Compose plugin downloads WiX 3.11 into the build (`downloadWix`, `unzipWix`). WiX 3.14 from winget would need administrator rights and the .NET 3.5 Windows feature; not needed.
- The first MSI (91 MB) had jpackage's defaults: `ALLUSERS=1` (machine-wide, UAC), `Manufacturer=Unbekannt` (the localized "Unknown") and an `UpgradeCode` derived from vendor and name, so it would have depended on the build machine's language. Decided 2026-11-07 (user): per-user install, vendor "MQTT Discover"; `upgradeUuid` is now fixed in `build.gradle.kts`.
- The jpackage launcher starts the JVM in a child `mqtt-discover.exe`; that child loads `runtime\bin\server\jvm.dll` with no Java on `PATH` and no `JAVA_HOME`.
- The MSI version must be `MAJOR.MINOR.BUILD` (MAJOR, MINOR ≤ 255, BUILD ≤ 65535); the build checks it (D17).
- Per-user MSI, 2026-11-07, silent `msiexec /qn` without elevation: 0.1.0 installs to `%LOCALAPPDATA%\mqtt-discover\` (exit 0, publisher "MQTT Discover", Start menu folder "MQTT Discover" and a desktop shortcut); the installed app opens with nothing on stderr; 0.1.1 (`-Pversion=0.1.1`) upgrades in place, leaving one entry at 0.1.1; uninstall removes the entry, the folder and both shortcuts. Apps & features shows the name `mqtt-discover` (jpackage takes it from `packageName`).
- Also fixed: Compose ran `run`, jlink and jpackage on the JDK running Gradle, so with `JAVA_HOME` on JDK 21 `run` failed with `UnsupportedClassVersionError` (classes are built for 25); `javaHome` now comes from the toolchain.
- Open: code signing.

```
gradlew.bat createDistributable
gradlew.bat packageMsi
```
