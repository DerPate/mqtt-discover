# Windows jpackage template overrides

`windowsMsi` passes this directory to jpackage as `--resource-dir`. Each file replaces the JDK resource of the same name;
every other resource comes from the toolchain's `jdk.jpackage`. Compose's own `packageMsi` cannot be used for this: it
clears the resource directory it is given (the same restriction that moved DEB and RPM to `linuxDeb`/`linuxRpm`).

| File | Source | Change |
| --- | --- | --- |
| `main.wxs` | Temurin 25.0.5.1+2 `jdk.jpackage` | Adds `JP_RECOVERED_INSTALLDIR` (AppSearch of the detected older product's per-user `InstallLocation`), `JpRestoreInstallDir` (seeds `INSTALLDIR` when none was chosen) and `JpRecoveredInstallDirSlash` |
| `InstallDirNotEmptyDlg.wxs` | Temurin 25.0.5.1+2 `jdk.jpackage` | The two `InstallDirDlg`/`Next` `NewDialog` conditions skip the "folder not empty" question only for the recovered folder |

Result: an upgrade over a recognized older installation goes into its folder without the existing-folder Yes/No warning.
A fresh install into any non-empty folder still asks. The changes are marked `MQTT Discover:`. The JDK copyright and
license notices stay in place (GPLv2 with the Classpath Exception).

## After a toolchain update

1. Extract the new templates from the toolchain used for packaging (Windows JDK, `jimage` is in its `bin`):

   ```powershell
   & "$jdk\bin\jimage.exe" extract --include 'regex:/jdk\.jpackage/jdk/jpackage/internal/resources/.*' --dir $out "$jdk\lib\modules"
   ```

2. Diff `$out\jdk.jpackage\jdk\jpackage\internal\resources\main.wxs` and `InstallDirNotEmptyDlg.wxs` against these
   files, ignoring the `MQTT Discover:` additions. Carry upstream changes over; keep the additions.
3. Update the version named in the table and in each file's header.
4. Run the upgrade check in `docs/release/platform-smoke.md` with an MSI built by `gradlew.bat windowsMsi`.
