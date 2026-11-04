# Releasing

Proposed process (D17 in the master plan); nothing here is automated yet, and no release has been tagged.

## Version

- The version is set in one place: `version=` in `gradle.properties`. The jar manifest, `build-info.properties` (read by the app as `BuildInfo`), the Compose distributables, the release archive and the Arch package all take it from there.
- Format: `MAJOR.MINOR.PATCH`, numbers only, MAJOR and MINOR ≤ 255, PATCH ≤ 65535. The build fails on anything else, because MSI (and DEB upstream ordering) would reject or misorder it later on the Windows machine. Pre-releases are a lower PATCH or MINOR, not a `-rc1` suffix.
- Every build records its commit (`commit=` in `build-info.properties`, `-dirty` when tracked files had uncommitted changes); the diagnostics report (`report.json` → `environment.appVersion`) carries the version, so load-run evidence can be tied to a build.

## Steps

1. Set `version=` in `gradle.properties`; commit (`build: release X.Y.Z`).
2. Run the gates on that commit: `./gradlew test integrationTest`, the load runs in `docs/evidence/README.md` (at least `loadBurst -PappDir`), the platform smoke checklist (`platform-smoke.md`) on each OS. Record results in `docs/evidence/release-gates.md` with the version and commit.
3. Tag the commit: `git tag -a vX.Y.Z -m "mqtt-discover X.Y.Z"` and push the tag.
4. Build the artifacts from the tag, on each OS (Compose cannot cross-build):
   - Linux: `./gradlew appImage` → `build/release/mqtt-discover-X.Y.Z-x86_64.AppImage` (single file; needs `mksquashfs` on the build host); `./gradlew appDirArchive` → `build/release/mqtt-discover-X.Y.Z-linux-x64.tar.gz` as the plain-directory alternative
   - Windows: `gradlew.bat appDirArchive` → `build\release\mqtt-discover-X.Y.Z-windows-x64.zip`
   - Arch Linux: `cd packaging/arch && makepkg -f` → `mqtt-discover-X.Y.Z.rN.gHASH-1-x86_64.pkg.tar.zst` (version plus commit count and hash, so pacman upgrades between commits; makepkg rewrites the `pkgver=` line in the PKGBUILD — don't commit that change)
5. Check that the artifact reports the right build: the first line of a diagnostics report or `unzip -p <jar> app/mqttdiscover/build-info.properties` shows version and a commit without `-dirty`.

## Open

- Where artifacts are published (Forgejo/Gitea release on `git.dominikbreu.dev`, a file share) and whether a CI job builds them.
- Code signing on Windows; MSI `upgradeUuid` and per-user install (D16).
- Whether the app shows its version to users (window title or an About entry) — a UI change, to be agreed first.
