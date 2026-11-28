---
type: subsystem
title: Website
description: The public MQTT Discover website in site/ — Astro pages plus Starlight guides, download links generated from release.json on each release, Node and Playwright tests, and deploy.sh mirroring dist/ to the server over rsync.
tags: [website, astro, starlight, downloads, deploy]
verified:
  - by: openwiki/0.9.0
    at: 2026-11-28T16:57:28.618Z
sources:
  - id: openwiki-source-c3d51c963bfe14d8abbc6545
    resource: repo://.onedev-buildspec.yml
  - id: openwiki-source-f9fcd54c085044947e657df9
    resource: repo://site/deploy.sh
  - id: openwiki-source-cb47fe9c0d47072a7555387e
    resource: repo://site/package.json
generated: { by: "claude-code", at: "2026-11-28T16:57:28.618Z" }
---

# Website

`site/` holds the public website (D29, domain `mqtt-discover.dominikbreu.dev`). `site/README.md` is the maintainer guide: develop and preview, checks, writing guides, release notes, downloads, branding, cookie consent and hosting.

## Structure

- **Astro 7** custom pages for the homepage, downloads, releases and 404 (`src/pages/`), with shared header, footer and wordmark components (`src/components/`) and styling in `src/styles/`.
- **Starlight** supplies the Markdown guides under `src/content/docs/guides/` (getting started, connections, topics and messages, publishing, troubleshooting) with navigation and local search. Release notes live in `src/content/releases/`.
- Self-hosted Inter and JetBrains Mono fonts; the favicon reuses the app icon; cookie consent (`vanilla-cookieconsent`) gates the analytics tag.

## Downloads

`src/data/release.json` describes the current release; `src/data/downloads.ts` turns it into the download cards. `scripts/release-data.mjs` regenerates the JSON in the OneDev Release job (D32): Linux links point to that run's files in the OneDev downloads directory, Windows links point to the files on the tag's GitHub release, which are linked, never copied. They appear only once the Windows workflow has attached zip, MSI and `SHA256SUMS-windows` (the script waits up to 20 minutes, reading the public GitHub API without a token); otherwise the page keeps the build-from-source route. See [Versioning, release and CI](../operations/release-and-ci.md).

## Commands

| Task | Command (in `site/`) |
| --- | --- |
| Dev server | `npm run dev` (127.0.0.1) |
| Build | `npm run build` → `dist/` |
| Tests | `npm test` (Node tests for the site, deploy script and release data); `npm run test:browser` (Playwright) |
| Deploy | `./deploy.sh [--host user@host] [--dir …/mqttdiscover] [--dry-run] [--no-build]` |

## Deploy

`deploy.sh` builds and checks the site, then mirrors `dist/` to the server over SSH with rsync. Host and directory come from options, then `DEPLOY_HOST`/`DEPLOY_DIR`, then a git-ignored `deploy.env` (`deploy.env.example`); the directory must end in `/mqttdiscover`, and a `root@` destination needs `--allow-root`. In CI the build runs in a step with no secrets and a separate step runs `deploy.sh --no-build` with the deploy key; the server limits that key to rsync into the site folder (`rrsync`, a deploy user that can write only there). GitHub never gets credentials for the server.

## Related pages

- [Versioning, release and CI](../operations/release-and-ci.md)
