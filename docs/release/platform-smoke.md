# Platform smoke checklist (spec §17)

Run on the release build of each OS, with the packaged app, not `./gradlew run`.

- Linux: `./gradlew createDistributable` → `build/compose/binaries/main/app/mqtt-discover/bin/mqtt-discover`
- Arch Linux package (D16): `./package-arch.sh -si` → `/usr/bin/mqtt-discover` with the system Java 25+ runtime
- Windows: `gradlew.bat createDistributable` → `build\compose\binaries\main\app\mqtt-discover\mqtt-discover.exe`

The app directory bundles its runtime (Linux `lib/runtime`, Windows `runtime\`; JDK 25, modules from `suggestRuntimeModules`). JVM options are in `lib/app/mqtt-discover.cfg` (Windows `app\mqtt-discover.cfg`): `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError --enable-native-access=ALL-UNNAMED -Djava.util.logging.manager=org.jboss.logmanager.LogManager`; Windows builds leave out `TrimNativeHeapInterval` (D15; one list `appJvmArgs` in `build.gradle.kts`).

Windows runs on 2026-11-07: Windows 11 Pro, 125 % display scaling, app version 0.1.0. Launched with `APPDATA`/`LOCALAPPDATA` pointed at a temporary directory, so the user's real files were not touched; the checks of the window used screenshots taken with `PrintWindow`.

| # | Check | Linux | Windows |
| --- | --- | --- | --- |
| 1 | Packaged launch on a machine (or account) without Java on `PATH` and without `JAVA_HOME`; the process uses the bundled runtime | Pass 2026-11-04 (Arch, `env -i` without Java; `libjvm.so` from `lib/runtime`; window up after 12 s) | Pass 2026-11-07 (`PATH` without Java, no `JAVA_HOME`; the launcher starts a child `mqtt-discover.exe` that loads `runtime\bin\server\jvm.dll`; window after 2.4 s; closing it exits with code 0) |
| 2 | Certificate selection through native file dialogs: CA file, PEM certificate + key, PFX bundle; paths with spaces and non-ASCII characters | Open | Open |
| 3 | PFX password prompt: wrong password shows the error in the dialog; right password connects | Open | Open |
| 4 | Clipboard: Copy topic, Copy all (payload), Copy to publisher | Open | Open |
| 5 | Publish: text, JSON, empty retained (clear), QoS 0/1/2 result lines | Open | Open |
| 6 | Configuration path: Linux `$XDG_CONFIG_HOME/mqtt-discover/profiles.json` (or `~/.config/…`); Windows `%APPDATA%\mqtt-discover\profiles.json` | Open | Pass 2026-11-07 (`%APPDATA%\mqtt-discover\profiles.json` created on first close, with the window size) |
| 7 | Log path: Linux `$XDG_STATE_HOME/mqtt-discover/mqtt-discover.log` (or `~/.local/state/…`); Windows `%LOCALAPPDATA%\mqtt-discover\logs\mqtt-discover.log`. No payloads, passwords or property values in it | Partly: file created on start (row 1 run) | Partly 2026-11-07: `%LOCALAPPDATA%\mqtt-discover\logs\mqtt-discover.log` created on start; only profile load/save lines, as no broker was connected |
| 8 | Log directory not writable (e.g. `chmod a-w` / deny write ACL): app starts, status strip shows "Logging is off: <dir> isn’t writable." | Open | Pass 2026-11-07 (deny-write ACL on the log folder via `icacls`: the app starts, no file is created, the strip shows "Logging is off: …\logs isn’t writable."; the long path used to push the counters off the strip, fixed: notices now give way to the counters) |
| 9 | HiDPI at 150 % and 200 %: tree columns, history column and publish bar stay usable and readable (Review Focus 4) | n/a | Open; at 125 % the main window opened wider than the screen and the profile dialog lost its Save/Cancel buttons to a long path, both fixed 2026-11-07 |
| 10 | Restart restores profiles and window size, but no message history, tree or draft | Open | Open |

## MSI upgrade into the installed folder (D46), open for the user

| # | Check | Windows |
| --- | --- | --- |
| U1 | MSI upgrade from the released 0.2.0 and 0.3.0 MSIs, installed at the default and at a custom folder, in a disposable account or VM, never over a real installation. Build the candidate above 0.3.0 (`gradlew.bat windowsMsi -Pversion=0.3.1`, never committed): jpackage derives the ProductCode from name and version, so a 0.3.0 candidate would install as maintenance of the released 0.3.0, not as an upgrade. Install with `msiexec /i <msi> /l*v upgrade.log` and record `JP_UPGRADABLE_FOUND`, `JP_RECOVERED_INSTALLDIR` and `INSTALLDIR` from the log. Expected: no "folder exists" warning, the new version lands in the old folder, one entry in Installed apps, profiles and saved messages kept | Open |
| U2 | Fresh install into a non-empty unrelated folder still asks; fresh install into an empty folder does not | Open |
