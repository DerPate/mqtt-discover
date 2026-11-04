# Platform smoke checklist (spec §17)

Run on the release build of each OS, with the packaged app, not `./gradlew run`.

- Linux: `./gradlew createDistributable` → `build/compose/binaries/main/app/mqtt-explorer/bin/mqtt-explorer`
- Arch Linux package (D16): `cd packaging/arch && makepkg -si` → `/usr/bin/mqtt-explorer` with the system Java 25+ runtime
- Windows: `gradlew.bat createDistributable` → `build\compose\binaries\main\app\mqtt-explorer\mqtt-explorer.exe`

The app directory bundles its runtime (`lib/runtime`, JDK 25, modules from `suggestRuntimeModules`). JVM options are in `lib/app/mqtt-explorer.cfg`: `-Xmx2g -XX:+UseZGC -XX:SoftMaxHeapSize=1g -XX:TrimNativeHeapInterval=5000 -XX:MaxDirectMemorySize=512m -XX:+ExitOnOutOfMemoryError -Djava.util.logging.manager=org.jboss.logmanager.LogManager` (D15; one list `appJvmArgs` in `build.gradle.kts`).

| # | Check | Linux | Windows |
| --- | --- | --- | --- |
| 1 | Packaged launch on a machine (or account) without Java on `PATH` and without `JAVA_HOME`; the process uses `lib/runtime` | Pass 2026-11-04 (Arch, `env -i` without Java; `libjvm.so` from `lib/runtime`; window up after 12 s) | Open |
| 2 | Certificate selection through native file dialogs: CA file, PEM certificate + key, PFX bundle; paths with spaces and non-ASCII characters | Open | Open |
| 3 | PFX password prompt: wrong password shows the error in the dialog; right password connects | Open | Open |
| 4 | Clipboard: Copy topic, Copy all (payload), Copy to publisher | Open | Open |
| 5 | Publish: text, JSON, empty retained (clear), QoS 0/1/2 result lines | Open | Open |
| 6 | Configuration path: Linux `$XDG_CONFIG_HOME/mqtt-explorer/profiles.json` (or `~/.config/…`); Windows `%APPDATA%\mqtt-explorer\profiles.json` | Open | Open |
| 7 | Log path: Linux `$XDG_STATE_HOME/mqtt-explorer/mqtt-explorer.log` (or `~/.local/state/…`); Windows `%LOCALAPPDATA%\mqtt-explorer\logs\mqtt-explorer.log`. No payloads, passwords or property values in it | Partly: file created on start (row 1 run) | Open |
| 8 | Log directory not writable (e.g. `chmod a-w` / deny write ACL): app starts, status strip shows "Logging is off: <dir> isn’t writable." | Open | Open |
| 9 | HiDPI at 150 % and 200 %: tree columns, history column and publish bar stay usable and readable (Review Focus 4) | n/a | Open |
| 10 | Restart restores profiles and window size, but no message history, tree or draft | Open | Open |
