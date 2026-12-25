---
type: feature
title: About dialog and release update hint
description: What the About dialog shows and copies (D19, BuildInfo, third-party licenses, the tour link) and how the release update hint (D42) checks the public release.json at most once a day, compares Semantic Versions and offers the downloads page without telemetry.
tags: [ui, about, update, release, privacy, build-info]
verified:
  - by: openwiki/0.9.0
    at: 2026-12-25T13:53:10.625Z
sources:
  - id: openwiki-source-c31ce284213fe72c12c90347
    resource: repo://src/main/kotlin/app/mqttdiscover/AppGraph.kt
  - id: openwiki-source-575d6a2194874496f71a8881
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/about/AboutDialog.kt
  - id: openwiki-source-e6c0e15dc84da1b0bea6d6cf
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/about/AboutInfo.kt
  - id: openwiki-source-32aae6d1b308f36c56b4f770
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/App.kt
  - id: openwiki-source-c8b091245451df83e884e57c
    resource: repo://src/main/kotlin/app/mqttdiscover/ui/status/StatusStrip.kt
  - id: openwiki-source-c0d80e5cf9afb6bbba543917
    resource: repo://src/main/kotlin/app/mqttdiscover/update/ReleaseUpdateService.kt
generated: { by: "claude-code", at: "2026-12-25T13:53:10.625Z" }
---

# About dialog and release update hint

## About dialog (D19)

ⓘ in the connection bar opens the About dialog (`ui/about/AboutDialog.kt`). Its data is an `AboutInfo` built from `BuildInfo` and the system (`AboutInfo.current`):

- version, short commit (seven hex digits, `-dirty` kept) and commit date, read from the jar's `build-info.properties` (see [Diagnostics and logging](../operations/diagnostics-and-logging.md) for how the build writes it);
- Java runtime, OS and the HiveMQ client version;
- the configuration and log folders, each with **Open folder**.

**Copy** puts the same facts on the clipboard as text for bug reports (`AboutInfo.asText`), with a hint that no profiles, passwords or keys are included. **All third-party licenses…** opens `LicensesWindow`, a searchable list of the runtime dependencies from `third-party-licenses.json` (generated at build time by the `licensee` plugin, report only) plus the bundled fonts (`ThirdPartyLicenses`). **Take the tour** starts the guided tour when the caller passes a handler (D45, see [First start and guided tour](first-start-and-tour.md)).

## Release update hint (D42)

Design: `docs/superpowers/specs/2026-12-12-release-update-hint-design.md`. The app tells the user about a newer final release without telemetry, error messages or automatic downloads.

### The check

`AppGraph` holds one `ReleaseUpdateService` for the whole process, shared by all workspaces. `Main` calls `AppGraph.startReleaseUpdateCheck()` once at startup; the check runs on `Dispatchers.IO`, never on the UI or a state-owner thread, and later calls do nothing.

1. **Throttle.** The time of the last attempt is read from `update-check.txt` next to `profiles.json`. If it is less than 24 hours ago (and not in the future), nothing is fetched. Otherwise the new attempt time is written first, through a temporary file and an atomic move, so a failed attempt counts too and restarts never cause a burst of requests. Nothing else about the check is stored.
2. **Fetch.** `httpManifestFetch` GETs `https://mqtt-discover.dominikbreu.dev/release.json` with the JDK `HttpClient` (the reason `java.net.http` is in the runtime image, see [Packaging](../operations/packaging.md)): 5 s connect and request timeout, redirects followed, `Accept: application/json`, at most 64 KiB read. A non-2xx status, an oversized body, invalid JSON or a missing textual `version` is an `IOException`.
3. **Failure.** Any exception other than cancellation is logged at debug level and shows nothing.
4. **Compare.** `noticeFor` parses both versions as Semantic Versioning 2.0.0 (`SemVer`, with pre-release precedence, numeric identifiers compared numerically, build metadata ignored). Only a **final** release newer than the installed version produces a `ReleaseNotice(version, security)`; previews are ignored. `security` is true only for the JSON boolean `true`.

### What the user sees

The status strip shows **Update available · vX.Y.Z** before the activity indicator, or **Security update · vX.Y.Z** in the warning colour when the release is marked as a security fix (see [Release and CI](../operations/release-and-ci.md): `security: true` in the release note's frontmatter). The compact layout keeps the hint whole and drops counters first (D44). Clicking it opens `https://mqtt-discover.dominikbreu.dev/downloads/` with `Desktop.browse` off the UI thread. If no browser starts (or there is no desktop), a notice at the right end of the strip shows the downloads link, clickable and selectable for copying, until dismissed.

### Where the manifest comes from

The OneDev Release job's website step runs `site/scripts/release-data.mjs`, which writes `src/data/release.json` for the downloads page and the same data to `public/release.json`, the endpoint the app reads; the security flag comes from the tag's release note (see [Project website](../website/site.md)).

## Tests

`ReleaseUpdateServiceTest` (throttle across restarts, failed attempts counting, SemVer precedence, previews ignored, manifest parsing and limits, quiet failures), `StatusStripUiTest` (hint copy and placement), `site/tests/release-data.test.mjs` (manifest and security flag), and the About tests `AboutInfoTest`, `AboutUiTest` and `ThirdPartyLicensesTest`.

## Related pages

- [Project website](../website/site.md)
- [Release and CI](../operations/release-and-ci.md)
- [Diagnostics and logging](../operations/diagnostics-and-logging.md)
- [Profiles and settings](../configuration/profiles.md)
