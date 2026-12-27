# Releasing

Proposed process (D17 in the master plan); artifacts are built in CI (D31). Tagged releases so far: `v0.1.0` and `v0.1.1` (both 2026-11-28) `v0.2.0` (2026-12-05), `v0.2.1` and `v0.2.2` (both 2026-12-06), `v0.3.0` (2026-12-12), `v0.4.0` (2026-12-16), `v0.4.1` (2026-12-27).

## Version

- The version is set in one place: `version=` in `gradle.properties`. The jar manifest, `build-info.properties` (read by the app as `BuildInfo`), the Compose distributables, the release archive and the Arch package all take it from there.
- Format: [Semantic Versioning 2.0.0](https://semver.org), `MAJOR.MINOR.PATCH[-PRE][+BUILD]`, for example `1.2.0` or `1.2.0-rc.1`. MAJOR and MINOR ≤ 255, PATCH ≤ 65535. The build fails on anything else, because MSI would reject it later on the Windows machine.
- Build info, the jar manifest and artifact names carry the full version. Installers (MSI, DEB, RPM) get only the numeric core (`1.2.0-rc.1` → `1.2.0`), so a pre-release and its final release have the same installer version: build installers from final releases only. The Arch package drops build metadata and the hyphen (`1.2.0rc.1.rN.gHASH`), which pacman sorts before `1.2.0`.
- Every build records its commit (`commit=` in `build-info.properties`, `-dirty` when tracked files had uncommitted changes); the diagnostics report (`report.json` → `environment.appVersion`) carries the version, so load-run evidence can be tied to a build.

## Steps

1. Set `version=` in `gradle.properties`, move the "Unreleased" section of `CHANGELOG.md` under the new version and date, and add `site/src/content/releases/X.Y.Z.md` with the same changes (`site/README.md` "Publish release notes"); if the release fixes a security issue, set `security: true` in that note's frontmatter, so the app's update hint says "Security update"; commit (`build: release X.Y.Z`).
2. Run the gates on that commit: `./gradlew test integrationTest`, the load runs in `docs/evidence/README.md` (at least `loadBurst -PappDir`), the platform smoke checklist (`platform-smoke.md`) on each OS. Record results in `docs/evidence/release-gates.md` with the version and commit.
3. Check that the CI job passed on that commit (the Release job does not run the unit tests again, D43), then tag it: `git tag -a vX.Y.Z -m "mqtt-discover X.Y.Z"` and push the tag to OneDev. The rest runs in CI (D31, BUILDING.md "CI"): OneDev's Release job builds and publishes the Linux artifacts, pushes the tag to the GitHub mirror and attaches them to the GitHub release; the tag starts `.github/workflows/release-windows.yml` there, which attaches the Windows zip, MSI and `SHA256SUMS-windows` to the same release. A tag with a pre-release suffix (`-rc.1`) becomes a GitHub pre-release. The Release job then redeploys the website with links to this release's files (D32, `site/README.md` "Automatic deployment"); Windows links appear once the Windows files are attached. The Release job stops at its first step (`packaging/ci/release-tag.sh`) when it was started by hand without a tag, or when the tag does not match `version=` in `gradle.properties`: a `v0.1.1` tag on a commit with `version=0.1.0` would ship files named 0.1.0. Then delete the tag, fix step 1 and tag again.
4. By hand, only when CI is unavailable, build the artifacts from the tag on each OS (Compose cannot cross-build):
   - Linux: `./gradlew appImage` → `build/release/mqtt-discover-X.Y.Z-x86_64.AppImage` (single file; needs `mksquashfs` on the build host); `./gradlew appDirArchive` → `build/release/mqtt-discover-X.Y.Z-linux-x64.tar.gz` as the plain-directory alternative
   - Windows: `gradlew.bat appDirArchive` → `build\release\mqtt-discover-X.Y.Z-windows-x64.zip`; `gradlew.bat windowsMsi` → `build\windows-packages\msi\mqtt-discover-X.Y.Z.msi`
   - DEB and RPM: `./gradlew linuxPackages` → `build/release/mqtt-discover_X.Y.Z-1_amd64.deb`, `mqtt-discover-X.Y.Z-1.x86_64.rpm` (bundled runtime, installed to `/opt/mqtt-discover`; needs `dpkg-deb`, `fakeroot`, `rpmbuild`)
   - Arch Linux: `./package-arch.sh` → `build/release/mqtt-discover-X.Y.Z.rN.gHASH-1-x86_64.pkg.tar.zst` (version plus commit count and hash, so pacman upgrades between commits)
5. Check that the artifact reports the right build: the first line of a diagnostics report or `unzip -p <jar> app/mqttdiscover/build-info.properties` shows version and a commit without `-dirty`.

## Open

- The Windows artifacts are only on GitHub Releases, not on the OneDev downloads page; the website links them there (D32).
- Code signing on Windows (candidate: Azure Artifact Signing from the Windows workflow). (MSI per-user install and fixed `upgradeUuid`: decided 2026-11-07, D16.)
- The About dialog that shows the version to users (agreed 2026-11-05; mockup first, see the master plan backlog).
