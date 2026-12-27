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
| — | `windowsMsi` | Windows only. No WiX install needed: the Compose plugin downloads WiX 3.11 into the build (`downloadWix`, `unzipWix`) and `windowsMsi` puts it on jpackage's `PATH`. |
| `dpkg-deb`, `fakeroot` / `rpmbuild` | `linuxDeb` / `linuxRpm` / `linuxPackages` | Debian/Ubuntu: `dpkg-dev fakeroot`; for the RPM also `rpm` (Debian/Ubuntu) or `rpm-build` (Fedora). The CI image has all three. |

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

A few unit tests assert wall-clock budgets measured on the development machine (`PerfBudget`: tree rebuild after 20,000 new topics < 50 ms, 25 MB row index < 3 s, search < 2 s). On a slower machine, `-PperfBudgetFactor=<n>` multiplies all of them; the OneDev jobs pass 10, as compiling on the shared agent took about 9× as long as locally. A failure message names both the scaled and the measured budget.

### Mutation testing

```
./gradlew pitest -PpitestPackages=payload    # mutate one package (comma-separated list for several)
./gradlew pitest                             # every package without Compose UI code
```

PIT (D52) makes small changes to the compiled production classes, such as `<` to `<=` or a removed call, and runs the unit tests against each one. A change no test notices "survives": the line runs during tests but no assertion depends on it. The report is `build/reports/pitest/index.html`. Tests from every package except `ui` count; integration tests are left out. A Kotlin filter plugin (`pitest-kotlin-plugin`) drops changes in code the compiler generates; a few still get through (removed `Intrinsics.checkNotNull` from `!!`, `closeFinally` from `use {}`). Some survivors are equivalent, meaning the change can't alter behavior; skip those. `-PpitestThreads=<n>` sets the number of test JVMs (default 4). The `payload` package takes about 7 minutes on a desktop machine, every package about 40 minutes. Not part of `check`, and nothing runs it on CI (D54): run it locally for the packages a change touches and look at the survivors in the changed code. The first run's triage is in `docs/evidence/mutation-testing-spike-2026-12-25.md`.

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
| DEB, RPM | Linux x86_64 | `./gradlew linuxPackages` | `mqtt-discover_<version>-1_amd64.deb`, `mqtt-discover-<version>-1.x86_64.rpm`: the app directory with its bundled runtime under `/opt/mqtt-discover`, menu entry, numeric version core |
| Arch package | Arch Linux | `./package-arch.sh` (add `-si` to install) | `mqtt-discover-<version>.r<N>.g<hash>-1-x86_64.pkg.tar.zst` |
| MSI | Windows | `gradlew.bat windowsMsi` | `build\windows-packages\msi\mqtt-discover-<version>.msi`, per-user install (D16) |

### App directory

The base of the Linux and Windows artifacts. `createDistributable` copies the jars, unpacks Skiko's native library next to them, writes `lib/app/mqtt-discover.cfg` (Windows `app\mqtt-discover.cfg`) with `appJvmArgs`, and builds a minimal runtime with jlink from the modules listed in `nativeDistributions.modules(...)`. After adding a dependency that needs another JDK module, run `./gradlew suggestRuntimeModules` and update that list; a missing module shows up only at run time as `ClassNotFoundException`. The app directory needs no installed Java.

### DEB and RPM

`linuxDeb` and `linuxRpm` run jpackage on the `createDistributable` app directory, so both packages carry the bundled runtime and need no installed Java. They install to `/opt/mqtt-discover`, add a menu entry (`Development;Network;`) and `LICENSE` (DEB: `/opt/mqtt-discover/share/doc/copyright`; RPM: `/usr/share/licenses/mqtt-discover-<version>/`), and get the numeric version core plus release `1`. `linuxPackages` builds both and copies them to `build/release/`.

They do not use Compose's `packageDeb`/`packageRpm`, because Compose passes its own `--resource-dir` after any extra arguments. jpackage takes its package templates from `packaging/linux/jpackage/` instead. Each is a copy of the JDK 25 jpackage template with one change, marked `CHANGED`:

- `control`, `mqtt-discover.spec`: dependencies jpackage misses. jpackage asks the build host's package database which packages provide the libraries the app loads. The CI image is Ubuntu, so the DEB lacked the libraries AWT loads only at run time (`libxi6`, `libxrender1`, `libxtst6`, `libasound2t64`), and the RPM, whose database is empty there, required nothing but `xdg-utils`. On Fedora 43 Skiko then failed to load. The RPM now requires the sonames that `ldd` reported as missing on Fedora 43, so Fedora, RHEL and openSUSE resolve them. After adding a native dependency, install both packages in plain `debian:trixie` and `fedora:43` containers and check `ldd` on `/opt/mqtt-discover/**/*.so` for `not found`. The DEB depends on `x11-xserver-utils` and the RPM on `/usr/bin/xrdb` for the HiDPI scale (D38).
- `postinst`, `prerm` (DEB): the menu entry may fail without failing the package. `xdg-desktop-menu` exits 3 when the system has no desktop menu (`/etc/xdg/menus`, `/usr/share/desktop-directories`), and the DEB scripts run with `set -e`, so dpkg left the package half-configured. The RPM scriptlets already ignore that failure.
- `mqtt-discover.desktop`: jpackage's `template.desktop` plus `StartupWMClass=app-mqttdiscover-MainKt`. GNOME matches an X11 window to its menu entry by WM_CLASS, which OpenJDK derives from the main class; without the key the dock shows no icon. `packaging/linux/mqtt-discover.desktop` (Arch, AppImage) carries the same line, and `DesktopEntryTest` checks both against the main class.

When the JDK is upgraded, compare the five files with the new JDK's templates (`jimage extract --include 'regex:.*jdk/jpackage/internal/resources/template\..*' $JAVA_HOME/lib/modules`).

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
gradlew.bat windowsMsi
```

The MSI installs per user without administrator rights into `%LOCALAPPDATA%\mqtt-discover`, with a Start menu entry and a desktop shortcut. Its `--win-upgrade-uuid` in `build.gradle.kts` is fixed for the life of the product: a new MSI with the same value upgrades the installed one in place, so never change it. Vendor is "MQTT Discover" (D16). `windowsMsi` calls jpackage directly on the app directory, as `linuxDeb`/`linuxRpm` do, because Compose's `packageMsi` clears the `--resource-dir` it is given; `packageMsi` is blocked. The WiX template overrides in `packaging/windows/jpackage` let an upgrade go into the installed folder without the existing-folder warning (D46, README.md there).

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

## CI (OneDev, GitHub mirror)

OneDev is the primary repository and CI; GitHub (`DerPate/mqtt-discover`) is a read-only mirror that also builds the Windows artifacts (D31). `.onedev-buildspec.yml` has four jobs:

| Job | Trigger | Does |
| --- | --- | --- |
| CI | every branch update | compile, `test`, `detekt spotlessCheck`; publishes the JUnit report |
| Release | tag `v*` | `appDirArchive appImage linuxPackages` (no unit tests: the CI job ran them on the tagged commit, D43) (tar.gz, AppImage, DEB, RPM), the Arch package, `SHA256SUMS` and `index.html` (`packaging/ci/checksums.sh`); publishes them as artifacts and as the project site, the downloads page linked from the README (`https://git.dominikbreu.dev/mqtt-discover/~sites/public/`); then pushes the tag to GitHub (`packaging/ci/github-mirror.sh`) and attaches the Linux files to the GitHub release (`packaging/ci/github-release.sh`); finally builds the website with links to this release and deploys it (D32, `site/README.md` "Automatic deployment"). Without a `v*` tag, or with a tag that does not match `version=` in `gradle.properties`, it stops at its first step (`packaging/ci/release-tag.sh`) |
| CI image | `main`, when `packaging/ci/*/Dockerfile`, the Gradle files or `site/package-lock.json` change | builds and pushes the images below to the OneDev registry (`ci:jdk25-4`, `ci:arch-2`, `ci:site-2`) |
| GitHub mirror | `main` updated | pushes `main` to GitHub, without force: a diverged mirror fails the job instead of being overwritten |

On GitHub, `.github/workflows/release-windows.yml` runs for each `v*` tag on `windows-latest` (free for public repositories): `test -PperfBudgetFactor=10`, `appDirArchive windowsMsi`, then attaches the zip, the MSI and `SHA256SUMS-windows` to the same release. Whichever side gets there first creates the release. It can also be started by hand (workflow_dispatch) and then only keeps the files as a workflow artifact.

Setup, once:

- GitHub: a fine-grained personal access token owned by the personal account, repository access only `DerPate/mqtt-discover`, permissions Contents read/write and Workflows read/write (a push that changes `.github/workflows/` is refused without it); Metadata read is added automatically.
- OneDev: the token as job secret `github-mirror-token` (Project → Settings → Build → Job Secrets), authorized for branch `main` and tags `v*` only.
- OneDev: the website deploy secrets `website-deploy-key`, `website-deploy-known-hosts` and `website-deploy-host`, and the server side (deploy user, `rrsync`), as described in `site/README.md` "Automatic deployment". GitHub gets no access to the server (D32).
- The token expires; when it does, the GitHub mirror job and the Release job's last step fail.

Images (`packaging/ci/`, build context is the repository root):

- `@server@/mqtt-discover/ci:jdk25-4` (`jdk/Dockerfile`): Eclipse Temurin 25 with `git`, `squashfs-tools`, `fakeroot` and `rpm` (jpackage's DEB and RPM; `dpkg-deb` is in the base image), `procps`, `curl` and `jq` (the GitHub release step) and the libraries Skiko needs for the UI tests (`libgl1`, `libx11-6`, `libfontconfig1`), the pinned AppImage runtime (`ORG_GRADLE_PROJECT_appImageRuntime`, checksum checked by the build as well) and a warm Gradle home (`GRADLE_USER_HOME=/opt/gradle-home`: Gradle, plugins, dependencies, Kotlin compiler, detekt, ktlint, PIT). Temurin rather than a distribution JDK because the tar.gz, the AppImage, the DEB and the RPM bundle this JDK, and Temurin's builds run on older glibc. Alpine (musl) and distroless (JRE only, no shell) cannot build the app.
- `@server@/mqtt-discover/ci:arch-2` (`arch/Dockerfile`): Arch Linux with `base-devel`, `git`, `jdk25-openjdk`, the package's runtime dependencies (`hicolor-icon-theme`, `xorg-xrdb`) and a warm Gradle home owned by `builder`; `packaging/ci/arch-package.sh` installs any PKGBUILD dependency the image lacks, then runs `makepkg` as `builder` on the checked-out commit.
- `@server@/mqtt-discover/ci:site-2` (`site/Dockerfile`): Node.js 26 with `rsync`, `openssh-client` and an npm cache warmed from `site/package-lock.json`, so the website step installs with `npm ci --offline`. The Release job's website and deploy steps use it; only the deploy step gets the deploy key.

The jobs download nothing: the full CI sequence and the Arch package were checked with networking off (`docker run --network none`). After a dependency change the CI image job refreshes the warm Gradle home; until a job runs on the new image, Gradle downloads only what is missing. Bump an image tag in the build spec when its Dockerfile changes.

### Memory and CPU per job

The jobs are built to fit 2 GB; the measurements below gave the container 4 CPUs, twice what the server has. The OneDev executor that runs them (Exec-1) gives a job 3 GB (memory limit 3072 MB) and sets no CPU limit, on a server with 2 cores and 7.8 GB RAM that it shares with OneDev itself, and it runs one job at a time. A job that keeps more than 2 cores busy slows the whole server down (D54).

Measured on 2026-11-07 in containers with `--memory=2g --cpus=4`:

| Job | Time | Peak |
| --- | --- | --- |
| CI sequence plus tar.gz and AppImage, CI image, no network | 95 s | 1,619 MiB |
| Arch package, arch image, no network | 44 s | 1,804 MiB |

The largest process is the Kotlin compile daemon (about 0.9 GB), and it stays alive after compiling. In one Gradle run, tests, jlink and mksquashfs start on top of it, and at 2 GB the kernel killed processes (the run with tests took 10 min and a UI test timed out; with 3 GB the same run passed in 88 s). So the jobs run Gradle in phases: `classes testClasses` first (the Release job: `classes`), then `pkill -f KotlinCompileDaemon`, then `test`, `detekt spotlessCheck` and the packaging tasks, which find the classes up to date and start no compiler. `--max-workers=2` keeps parallel work bounded, and `-PperfBudgetFactor=10` scales the tests' wall-clock budgets for the shared agent (first server run, 2026-11-07: everything passed except the 50 ms tree-rebuild budget; compiling took 1 min 57 s there against 13 s in the local container test).

Not helpful, tried: compiling Kotlin inside the Gradle daemon (`kotlin.compiler.execution.strategy=in-process`) makes the Gradle daemon grow to about 1 GB and get killed; capping the Kotlin daemon's heap barely lowers its footprint; the `out-of-process` strategy no longer exists in Kotlin 2.4. mksquashfs sizes its cache limit from the host's RAM, not the container's (3.9 GB inside a 2 GB container); the build caps it with `-mem 256M`.

A job's memory requirement in OneDev only steers scheduling; the actual limit is the job executor's memory limit (Exec-1: 3072 MB), otherwise the JVMs size their heaps from the host's RAM. Exec-1 has no CPU limit, so a JVM sizes its thread pools from the server's 2 cores.

Not in CI: `integrationTest` and the load runs (HiveMQ through Testcontainers, so the executor would need the Docker socket, and the broker's memory comes on top). Windows artifacts are built on the GitHub mirror (above).

## Releasing

Version bump, gates, tag and per-OS builds are described in `docs/release/README.md`.
