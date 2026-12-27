---
type: operations
title: Versioning, release and CI
description: How MQTT Discover is versioned and released — the single version in gradle.properties and its rules, the OneDev CI, Release, CI image and GitHub mirror jobs, the tag check, the Windows workflow on the read-only GitHub mirror, checksums and download pages, and the website deploy at the end of a release.
tags: [release, ci, onedev, github, versioning, windows, website]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-27T15:56:27.689Z
sources:
  - id: openwiki-source-f6c01bc0451972b24ce76bf5
    resource: repo://.github/workflows/release-windows.yml
  - id: openwiki-source-c3d51c963bfe14d8abbc6545
    resource: repo://.onedev-buildspec.yml
  - id: openwiki-source-8dadd527bf687785be1aa213
    resource: repo://BUILDING.md
  - id: openwiki-source-ca6cb4b1a14fd7969dfae3ec
    resource: repo://CHANGELOG.md
  - id: openwiki-source-61778266a72ab4ca2bdddd6a
    resource: repo://docs/release/README.md
  - id: openwiki-source-1bd9d82ca9044e942171ad82
    resource: repo://docs/superpowers/plans/2026-11-03-mqtt-discover-master.md
  - id: openwiki-source-b68c69ba290f0fee793ec69b
    resource: repo://gradle.properties
  - id: openwiki-source-3fd3a92843e8eb6580edb1b8
    resource: repo://packaging/ci/github-mirror.sh
  - id: openwiki-source-ea7f3a3a293eef388cf0880a
    resource: repo://packaging/ci/release-tag.sh
generated: { by: "claude-code", at: "2026-12-27T15:56:27.689Z" }
---

# Versioning, release and CI

The release process is in `docs/release/README.md` (decision D17), CI hosting in D31 and the website step in D32. `BUILDING.md` "CI" describes the jobs for people running them.

## Version

- **One source.** `version=` in `gradle.properties` is the only place the version is set. The jar manifest, `build-info.properties` (read by the app as `BuildInfo`), the distributables, the release archives and the Arch package all read it.
- **Format.** Semantic Versioning 2.0.0, `MAJOR.MINOR.PATCH[-PRE][+BUILD]`, with MAJOR and MINOR ≤ 255 and PATCH ≤ 65535; the build fails on anything else rather than letting the MSI fail later on Windows.
- **Installers** (MSI, DEB, RPM) get only the numeric core (`1.2.0-rc.1` → `1.2.0`), so installers should be built from final releases. The Arch package version drops build metadata and the hyphen and adds the commit count and hash, so pacman upgrades between commits.
- **Commit.** Every build records its commit (`-dirty` when tracked files had uncommitted changes) and the commit date in `build-info.properties`; the diagnostics report carries the version, so load-run evidence can be tied to a build. See [Diagnostics and logging](diagnostics-and-logging.md).

## Changelog

`CHANGELOG.md` (Keep a Changelog format) lists the changes per version and keeps what is not released yet under "Unreleased". The website's release notes (`site/src/content/releases/<version>.md`) are written only for tagged releases, from the same entries; every tagged release from 0.1.0 to 0.4.0 has a note (0.1.1 changed only the release process). A note with `security: true` in its frontmatter makes the app's update hint say "Security update" (see [About dialog and release update hint](../ui/about-and-update-hint.md)). See [Website](../website/site.md).

## Repositories

OneDev (`git.dominikbreu.dev`) is the primary repository and CI. GitHub (`DerPate/mqtt-discover`) is a **read-only mirror** fed by OneDev jobs; nobody pushes to it directly. The mirror never gets credentials for the user's server (D32): one compromised npm package on a GitHub runner must not be able to reach it.

## OneDev jobs (`.onedev-buildspec.yml`)

Jobs run in images built from `packaging/ci/` (`jdk`, `arch`, `site`) that hold every tool and a warm Gradle home, so a job downloads nothing. Each job fits 2 GB: Gradle runs in phases with `--max-workers=2`, and the Kotlin compile daemon is killed after compiling. The executor (Exec-1) allows 3 GB, sets no CPU limit and runs one job at a time, on a server with 2 cores and 7.8 GB RAM shared with OneDev itself (`BUILDING.md` "Memory and CPU per job"). Shared agents are slow, so wall-clock test budgets are scaled with `-PperfBudgetFactor=10`. `integrationTest`, load runs, Windows builds and mutation testing do not run on OneDev; PIT runs only locally (D54: the weekly PIT job drove the 2-core server to a load of 15–25 and was removed, see [Mutation testing](../testing/mutation-testing.md)).

| Job | Trigger | Steps |
| --- | --- | --- |
| **CI** | any branch update | `classes testClasses`, `test`, `detekt spotlessCheck`; publishes the JUnit report |
| **Release** | a `v*` tag | tag check → `appDirArchive appImage linuxPackages` (no unit tests, D43) → Arch package → checksums → publish artifacts and the downloads page → push the tag to the mirror and attach the Linux files to the GitHub release → website build → website deploy |
| **CI image** | `main` updates | rebuilds the `jdk`, `arch` and `site` images into the OneDev registry (currently tagged `jdk25-4`, `arch-2`, `site-2`) |
| **GitHub mirror** | `main` updates | pushes `main` to the mirror, never with force |

Details of the Release job:

1. **Tag check** (`packaging/ci/release-tag.sh`). Stops the job unless it runs for a `v*` tag that equals `v` + `version=` in `gradle.properties`. A hand-started run once published untagged downloads, and a `v0.1.1` tag on a `version=0.1.0` commit once produced files named 0.1.0 (both 2026-11-28); the fix is to delete the tag, set the version, commit and tag again.
2. **Linux artifacts.** The job compiles but does not run the unit tests again (D43): the CI job already ran them on the commit, and reruns on the shared agent failed releases on timing-sensitive tests, so the CI job must have passed before tagging. The AppImage runtime comes from the image (`ORG_GRADLE_PROJECT_appImageRuntime`), not GitHub. The Arch package is built in the Arch image (`packaging/ci/arch-package.sh`). See [Packaging](packaging.md).
3. **Checksums and downloads page** (`packaging/ci/checksums.sh`): `SHA256SUMS` and an `index.html` describing each file, published as job artifacts and as the OneDev project site.
4. **GitHub release.** Only after the Linux artifacts exist is the tag pushed to the mirror (`github-mirror.sh` with the `github-mirror-token` job secret, a fine-grained token for this repository only; the token goes in an HTTP header, never the URL). `github-release.sh` creates the release if the Windows workflow hasn't yet and attaches the Linux files; reruns replace assets of the same name. So a failed Linux build never starts a Windows build.
5. **Website** (D32). One step runs npm with no secret: `site/scripts/release-data.mjs` regenerates `site/src/data/release.json` with this run's Linux files and, after waiting up to 20 minutes for the Windows workflow, the Windows files on the GitHub release; then it builds and tests the site. A separate step holds the deploy secrets and only runs `site/deploy.sh --no-build` (rsync over SSH); the server restricts that key to rsync into the site folder. See [Website](../website/site.md).

## Windows workflow on the mirror

Compose cannot cross-build, so `.github/workflows/release-windows.yml` builds the Windows artifacts on a GitHub-hosted Windows runner when the tag reaches the mirror (or by hand via `workflow_dispatch`, without attaching anything). It sets up Temurin 25, runs `test -PperfBudgetFactor=10`, then `appDirArchive windowsMsi` (Compose's `packageMsi` is blocked, see [Packaging](packaging.md)), writes `SHA256SUMS-windows`, uploads a workflow artifact and, for a tag, attaches zip, MSI and checksums to the same GitHub release (creating it as a pre-release for a tag with `-`). Actions are pinned by commit hash. The Windows files live only on GitHub Releases; the website links to them there and never copies them.

## Releasing, in short

1. Set `version=`, move the "Unreleased" section of `CHANGELOG.md` under the new version and date, add the matching website release notes `site/src/content/releases/X.Y.Z.md` (with `security: true` for a security fix), and commit (`build: release X.Y.Z`).
2. Run the gates on that commit (`./gradlew test integrationTest`, at least `loadBurst -PappDir`, the platform smoke checklist) and record them in `docs/evidence/release-gates.md`.
3. Check that the OneDev CI job passed on that commit, then push an annotated `vX.Y.Z` tag to OneDev; CI does the rest.
4. Check the artifact: `build-info.properties` in the jar shows the version and a commit without `-dirty`.

Tagged releases so far (`docs/release/README.md`): `v0.1.0` and `v0.1.1` (2026-11-28), `v0.2.0` (2026-12-05), `v0.2.1` and `v0.2.2` (2026-12-06), `v0.3.0` (2026-12-12) and `v0.4.0` (2026-12-16); `gradle.properties` is at `0.4.0`.

Open items (`docs/release/README.md` "Open"): Windows code signing; Windows artifacts on the OneDev downloads page.

## Related pages

- [Packaging](packaging.md)
- [Windows](windows.md)
- [Website](../website/site.md)
- [Mutation testing](../testing/mutation-testing.md)
