---
type: operations
title: Windows
description: Building, packaging and running MQTT Discover on Windows — the JDK the build uses, the app directory and per-user MSI, Windows paths for profiles and logs, JVM options that differ from Linux, line endings in a Windows checkout, and what the Windows run of 2026-11-07 covered.
tags: [windows, packaging, msi, jpackage, wix, line-endings, hidpi, release]
sources:
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-8dadd527bf687785be1aa213
    resource: repo://BUILDING.md
  - id: openwiki-source-3c099d9af7cba6b30d6eaf07
    resource: repo://.gitattributes
  - id: openwiki-source-653b13fe1df4602133b3d8bf
    resource: repo://docs/evidence/packaging.md
  - id: openwiki-source-9cb5fa1acbb83c0f52179cf9
    resource: repo://docs/release/platform-smoke.md
  - id: openwiki-source-757b7a134e99a8de07d127dc
    resource: repo://docs/evidence/release-gates.md
  - id: openwiki-source-5f280a5e17e03177174c37b2
    resource: repo://docs/evidence/README.md
  - id: openwiki-source-d3085583d83127a3cb4e9032
    resource: repo://src/main/kotlin/app/mqttdiscover/profiles/ConfigLocation.kt
  - id: openwiki-source-0a93fe897ac097e87b4cbeb6
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/WindowPlacement.kt
  - id: openwiki-source-c8b091245451df83e884e57c
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/status/StatusStrip.kt
generated: { by: "claude-code", at: "2026-11-07T13:04:10.000Z" }
---

# Windows

Compose Desktop cannot cross-build, so every Windows artifact and check runs on a Windows machine. The commands are the same Gradle tasks as on Linux, through `gradlew.bat`. General packaging background is on [Packaging](packaging.md).

## Prerequisites

| What | Notes |
| --- | --- |
| JDK 25 | Found by the Gradle toolchain (`kotlin { jvmToolchain(javaVersion) }`, `javaVersion = 25`), for example Eclipse Adoptium 25 under `C:\Program Files\Eclipse Adoptium`. `JAVA_HOME` may point at an older JDK (Gradle runs on ≥ 17): compiling, tests, `run`, jlink and jpackage all take the toolchain JDK, because `compose.desktop.application.javaHome` is set from `javaToolchains.launcherFor(...)`. Before that setting, `gradlew.bat run` with `JAVA_HOME` on JDK 21 failed with `UnsupportedClassVersionError` (class file version 69), and the app directory would have bundled a JDK 21 runtime. |
| Docker Desktop | `integrationTest` and the load runs (Testcontainers starts `hivemq/hivemq-ce`). |
| WiX | Nothing to install. The Compose plugin downloads WiX 3.11 into the build (`downloadWix`, `unzipWix`) and hands it to jpackage. WiX 3.14 from winget would need administrator rights and the .NET 3.5 Windows feature. |

## Artifacts

| Task | Output |
| --- | --- |
| `gradlew.bat createDistributable` | `build\compose\binaries\main\app\mqtt-discover\`: `mqtt-discover.exe`, `app\` (jars and `mqtt-discover.cfg` with the JVM options) and `runtime\` (jlink'd JDK 25). The Linux layout has `lib/app` and `lib/runtime` instead. |
| `gradlew.bat appDirArchive` | `build\release\mqtt-discover-<version>-windows-x64.zip` (about 90 MB) |
| `gradlew.bat packageMsi` | `build\compose\binaries\main\msi\mqtt-discover-<version>.msi` (about 92 MB) |

The jpackage launcher starts the JVM in a child `mqtt-discover.exe`; the child loads `runtime\bin\server\jvm.dll`, so no Java on `PATH` and no `JAVA_HOME` are needed. Process inspection (window handle, memory, modules) has to look at that child, not at the launcher.

### MSI

Settings in `nativeDistributions.windows` (decision D16, user 2026-11-07):

- **Per-user install** (`perUserInstall = true`): no administrator rights, installs to `%LOCALAPPDATA%\mqtt-discover\`, Start menu folder "MQTT Discover" and a desktop shortcut.
- **Vendor** "MQTT Discover". Without it the MSI showed jpackage's localized default (`Manufacturer = Unbekannt` on a German system).
- **Fixed `upgradeUuid`**: Windows upgrades an installed MSI in place only when the upgrade code matches. jpackage's default derives it from vendor and name, so it would have changed with the build machine's language. Never change the value.
- Apps & features shows the name `mqtt-discover`, taken from `packageName`, which also names the install folder and the `.exe`.
- The MSI version is the numeric core `MAJOR.MINOR.BUILD` (MAJOR, MINOR ≤ 255, BUILD ≤ 65535); the build rejects versions outside it (D17).

Checked 2026-11-07 with silent `msiexec /qn`, no elevation: 0.1.0 installs (exit 0), the installed app starts with nothing on stderr, 0.1.1 (`-Pversion=0.1.1`) upgrades in place to a single entry, and uninstall removes the entry, the folder and both shortcuts. Code signing is open.

## JVM options on Windows

`appJvmArgs` depends on the build OS. Windows builds leave out `-XX:TrimNativeHeapInterval=5000`: native heap trimming is glibc only, and on Windows the JVM printed "Native heap trim is not supported on this platform". Both OSes get `--enable-native-access=ALL-UNNAMED`, which silences the JDK 25 restricted-method warnings from Skiko and JNA loading their native libraries (D15).

## Paths

| | Windows | Linux |
| --- | --- | --- |
| Profiles | `%APPDATA%\mqtt-discover\profiles.json` | `$XDG_CONFIG_HOME/mqtt-discover/profiles.json` |
| Log | `%LOCALAPPDATA%\mqtt-discover\logs\mqtt-discover.log` | `$XDG_STATE_HOME/mqtt-discover/mqtt-discover.log` |

Both come from environment variables in `ConfigLocation`, so tests, smoke runs and load runs point `APPDATA`/`LOCALAPPDATA` at a temporary directory instead of the user's real files. If the log folder is not writable (for example a deny-write ACL set with `icacls`), the app starts without a log file and the status strip shows "Logging is off: <dir> isn’t writable."; notices like this give way to the counters and end with an ellipsis, so a long Windows path no longer pushes the counters off the strip.

## Display scaling

On Windows, AWT user-space units match Compose dp, so at 125 % a 1920×1200 screen is 1536×960 dp. The main window opens at the saved size (or 1600×900 dp) shrunk to the primary screen's usable area (`GraphicsEnvironment.maximumWindowBounds`) and centered (`initialWindowSize`, `primaryScreenArea`); before that it ran past the screen edge at the platform's cascade position. In the profile dialog the "Saved to …" hint wraps beside Save and Cancel. HiDPI at 150 % and 200 % is still open (platform smoke row 9).

Screenshots of the app for checks must come from a DPI-aware process (`SetProcessDPIAware`), otherwise `GetWindowRect` returns scaled coordinates and the capture is cropped.

## Repository checkout

Git for Windows sets `core.autocrlf=true` system-wide. Without `.gitattributes` that turned a Windows checkout into CRLF: WSL git saw every file as modified, `gradlew` lost its shebang on Linux, and Spotless (which follows git's line-ending settings) wanted CRLF on Windows and LF on Linux. `.gitattributes` now pins `* text=auto eol=lf`, with CRLF only for `*.bat` and `*.cmd`.

The build's git calls (commit and `-dirty` marker for build info) run with `--no-optional-locks`, so an interrupted build no longer leaves an empty `.git/index.lock` that blocks later git commands.

## Load runs

`.\gradlew.bat loadNormal -Pduration=PT2M` and `.\gradlew.bat loadBurst` with Docker Desktop running. The runner sets `APPDATA` and `LOCALAPPDATA` for the app process and stops it with `Process.destroy()` (TerminateProcess), so the final `report.json` is the last periodic write. Resident memory is the OSHI working set. See [Load harness and release gates](load-harness-and-release-gates.md).

## State of the Windows checks (2026-11-07)

Machine: Windows 11 Pro, Intel Core i7-13700HX, 32 GB, 125 % scaling, Eclipse Adoptium 25.0.5.

- 347 unit tests (one Linux-only `VmRSS` case skipped) and 32 integration tests pass, including `ProcessMemoryTest` (D11).
- `loadBurst`: 9,326 deliveries/s peak, ingress loss 0, peak 1.09 GB; `loadNormal` (2 min): 60,000 received, loss 0, flush p95 259 ms, display p95 53 ms, peak 1.27 GB.
- Platform smoke: rows 1 (packaged launch without Java), 6 (profiles path) and 8 (unwritable log folder) pass; row 7 (log path) partly.
- Open: smoke rows 2–5, 9 and 10 (file dialogs with spaces and non-ASCII paths, PFX prompt, clipboard, publish, HiDPI 150 %/200 %, restart), interaction latency during load, a Windows soak, code signing.

## Related pages

- [Packaging](packaging.md)
- [Load harness and release gates](load-harness-and-release-gates.md)
- [Diagnostics and logging](diagnostics-and-logging.md)
- [Quickstart](../quickstart.md)
