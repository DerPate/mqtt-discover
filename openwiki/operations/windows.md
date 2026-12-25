---
type: operations
title: Windows
description: Building, packaging and running MQTT Discover on Windows — the JDK the build uses, the app directory and per-user MSI, release builds on the GitHub mirror, the app icon and dark native title bar, Windows paths for profiles and logs, JVM options that differ from Linux, line endings in a Windows checkout, and what the Windows runs covered.
tags: [windows, packaging, msi, jpackage, wix, line-endings, hidpi, release, title-bar]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-3c099d9af7cba6b30d6eaf07
    resource: repo://.gitattributes
  - id: openwiki-source-f6c01bc0451972b24ce76bf5
    resource: repo://.github/workflows/release-windows.yml
  - id: openwiki-source-2a9daaac1604f238ef4c63fb
    resource: repo://build.gradle.kts
  - id: openwiki-source-a82147171f70efb434acb0f0
    resource: repo://packaging/windows/jpackage/README.md
  - id: openwiki-source-65497717aa7f8739a2644e65
    resource: repo://src/main/kotlin/app/mqttdiscover/Main.kt
  - id: openwiki-source-0a93fe897ac097e87b4cbeb6
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/WindowPlacement.kt
  - id: openwiki-source-23b4300bf7c1e163d4dde07b
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/WindowsTitleBar.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# Windows

Compose Desktop cannot cross-build, so every Windows artifact and check runs on Windows. Release artifacts are built by `.github/workflows/release-windows.yml` on a GitHub-hosted Windows runner when a `v*` tag reaches the GitHub mirror (D31, see [Versioning, release and CI](release-and-ci.md)); other Windows checks need the user's Windows machine. The commands are the same Gradle tasks as on Linux, through `gradlew.bat`. General packaging background is on [Packaging](packaging.md).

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
| `gradlew.bat windowsMsi` | `build\windows-packages\msi\mqtt-discover-<version>.msi` (about 92 MB). Compose's `packageMsi` is blocked: it would drop the WiX template overrides below |

The jpackage launcher starts the JVM in a child `mqtt-discover.exe`; the child loads `runtime\bin\server\jvm.dll`, so no Java on `PATH` and no `JAVA_HOME` are needed. Process inspection (window handle, memory, modules) has to look at that child, not at the launcher.

### MSI

The `windowsMsi` task runs jpackage over the app directory with these settings (decision D16, user 2026-11-07; D46 for upgrades):

- **Per-user install** (`--win-per-user-install`): no administrator rights, installs to `%LOCALAPPDATA%\mqtt-discover\` with a folder chooser, Start menu folder "MQTT Discover" and a desktop shortcut.
- **Upgrades into the installed folder** (D46). `packaging/windows/jpackage/` overrides jpackage's `main.wxs` and `InstallDirNotEmptyDlg.wxs` (taken from Temurin 25.0.5.1+2): the installer looks up the older product's per-user `InstallLocation`, uses it as `INSTALLDIR` when none was chosen, and skips the "folder not empty" question only for that recovered folder, so an upgrade lands in the old folder without the warning while a fresh install into another non-empty folder still asks. After a JDK toolchain update the templates must be re-extracted and diffed (the README there). The upgrade checks U1/U2 in `docs/release/platform-smoke.md` are open.
- **Vendor** "MQTT Discover". Without it the MSI showed jpackage's localized default (`Manufacturer = Unbekannt` on a German system).
- **Fixed `upgradeUuid`**: Windows upgrades an installed MSI in place only when the upgrade code matches. jpackage's default derives it from vendor and name, so it would have changed with the build machine's language. Never change the value.
- Apps & features shows the name `mqtt-discover`, taken from `packageName`, which also names the install folder and the `.exe`.
- The MSI version is the numeric core `MAJOR.MINOR.BUILD` (MAJOR, MINOR ≤ 255, BUILD ≤ 65535); the build rejects versions outside it (D17).

The exe, the shortcuts and Add/Remove Programs use `packaging/windows/mqtt-discover.ico` (without it jpackage shows the Compose logo).

Checked 2026-11-07 with silent `msiexec /qn`, no elevation: 0.1.0 installs (exit 0), the installed app starts with nothing on stderr, 0.1.1 (`-Pversion=0.1.1`) upgrades in place to a single entry, and uninstall removes the entry, the folder and both shortcuts. Code signing is open.

## Window icon and title bar

Decision D30: the runtime window and taskbar use the app icon (`/icons/mqtt-discover.png`, copied into the jar from `packaging/linux/icons`; a missing icon keeps the platform default instead of failing startup). `WindowsTitleBar.apply` asks the desktop window manager (`dwmapi` `DwmSetWindowAttribute` through JNA) for immersive dark mode (off for a light theme, on otherwise) and, on Windows 11, caption, text and border colours from the current theme tokens (`Tokens.bg`, `Tokens.text`, `Tokens.line`). `Main` runs it in a `LaunchedEffect` keyed on the window and `Tokens.theme`, so switching the theme (D48) recolours the title bar. Windows 10 20H1+ takes only the dark flag. Any failure is logged at debug level and leaves the default title bar; on other OSes the call does nothing and the window manager keeps its native styling. A new icon design is still open.

## JVM options on Windows

`appJvmArgs` depends on the build OS. Windows builds leave out `-XX:TrimNativeHeapInterval=5000`: native heap trimming is glibc only, and on Windows the JVM printed "Native heap trim is not supported on this platform". Both OSes get `--enable-native-access=ALL-UNNAMED`, which silences the JDK 25 restricted-method warnings from Skiko and JNA loading their native libraries (D15).

## Paths

| | Windows | Linux |
| --- | --- | --- |
| Profiles | `%APPDATA%\mqtt-discover\profiles.json` | `$XDG_CONFIG_HOME/mqtt-discover/profiles.json` |
| Log | `%LOCALAPPDATA%\mqtt-discover\logs\mqtt-discover.log` | `$XDG_STATE_HOME/mqtt-discover/mqtt-discover.log` |

Both come from environment variables in `ConfigLocation`, so tests, smoke runs and load runs point `APPDATA`/`LOCALAPPDATA` at a temporary directory instead of the user's real files. If the log folder is not writable (for example a deny-write ACL set with `icacls`), the app starts without a log file and the status strip shows "Logging is off: <dir> isn’t writable."; notices like this give way to the counters and end with an ellipsis, so a long Windows path no longer pushes the counters off the strip.

## Display scaling

On Windows, AWT user-space units match Compose dp, so at 125 % a 1920×1200 screen is 1536×960 dp. The main window opens at the saved size (or 1600×900 dp) shrunk to the primary screen's usable area (`GraphicsEnvironment.maximumWindowBounds`) and centered (`initialWindowSize`, `primaryScreenArea`); before that it ran past the screen edge at the platform's cascade position. In the profile dialog the "Saved to …" hint wraps beside Save and Cancel. The window also gets a minimum size (`applyMinimumSize`, shrunk to the screen when the screen is smaller). HiDPI at 150 % and 200 % is still open (platform smoke row 9).

An open report (2026-12-25) is a window that grows behind the taskbar after being dragged from the laptop screen to an external monitor. `WindowGeometryLog` writes the window and screen geometry, including the native `GetWindowRect` rectangle and `GetDpiForWindow` DPI, to the log to find the cause (see [Diagnostics and logging](diagnostics-and-logging.md) and [Themes, layout and window](../ui/themes-and-window.md)).

Screenshots of the app for checks must come from a DPI-aware process (`SetProcessDPIAware`), otherwise `GetWindowRect` returns scaled coordinates and the capture is cropped.

## Repository checkout

Git for Windows sets `core.autocrlf=true` system-wide. Without `.gitattributes` that turned a Windows checkout into CRLF: WSL git saw every file as modified, `gradlew` lost its shebang on Linux, and Spotless (which follows git's line-ending settings) wanted CRLF on Windows and LF on Linux. `.gitattributes` now pins `* text=auto eol=lf`, with CRLF only for `*.bat` and `*.cmd`.

The build's git calls (commit and `-dirty` marker for build info) run with `--no-optional-locks`, so an interrupted build no longer leaves an empty `.git/index.lock` that blocks later git commands.

## Load runs

`.\gradlew.bat loadNormal -Pduration=PT2M` and `.\gradlew.bat loadBurst` with Docker Desktop running. The runner sets `APPDATA` and `LOCALAPPDATA` for the app process and stops it with `Process.destroy()` (TerminateProcess), so the final `report.json` is the last periodic write. Resident memory is the OSHI working set. See [Load harness and release gates](load-harness-and-release-gates.md).

## State of the Windows checks

### 2026-11-07

Machine: Windows 11 Pro, Intel Core i7-13700HX, 32 GB, 125 % scaling, Eclipse Adoptium 25.0.5.

- 347 unit tests (one Linux-only `VmRSS` case skipped) and 32 integration tests pass, including `ProcessMemoryTest` (D11).
- `loadBurst`: 9,326 deliveries/s peak, ingress loss 0, peak 1.09 GB; `loadNormal` (2 min): 60,000 received, loss 0, flush p95 259 ms, display p95 53 ms, peak 1.27 GB.
- Platform smoke: rows 1 (packaged launch without Java), 6 (profiles path) and 8 (unwritable log folder) pass; row 7 (log path) partly.
- Open then: smoke rows 2–5, 9 and 10 (file dialogs with spaces and non-ASCII paths, PFX prompt, clipboard, publish, HiDPI 150 %/200 %, restart), interaction latency during load, a Windows soak, code signing.

### Slice 5 (2026-11-28)

On Windows 11 Pro with JDK 25: `./gradlew check` 565 tests, 0 failed, 12 skipped; `integrationTest` 34 tests, 0 failed when run alone (a run in parallel with unit tests lost HiveMQ containers). The read-only-directory export test is skipped on Windows and has to run on Linux. Manual Changes-view and export checks on Windows are open (`docs/evidence/slice-5.md`).

## Related pages

- [Packaging](packaging.md)
- [Versioning, release and CI](release-and-ci.md)
- [Load harness and release gates](load-harness-and-release-gates.md)
- [Diagnostics and logging](diagnostics-and-logging.md)
- [Themes, layout and window](../ui/themes-and-window.md)
- [Quickstart](../quickstart.md)
