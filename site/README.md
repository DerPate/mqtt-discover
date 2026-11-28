# MQTT Discover website

Static website for `https://mqtt-discover.dominikbreu.dev`. Custom Astro pages provide
the homepage, downloads and release notes; [Starlight](https://starlight.astro.build/)
provides Markdown guides, navigation, code blocks, table of contents and local Pagefind search.
No Node server, broker connection, account or remote search service is needed in production.

## Develop and preview

Requires Node.js **22.23.4 or newer** and npm. From this directory:

```sh
npm ci
npm run dev
```

For a production preview, including the generated search index:

```sh
npm run build
npm run preview
```

Open the local address printed by Astro. Full-text search is generated at build time;
use the production preview to check it. The site builds independently of Gradle.

## Check

```sh
npm run build
npm test
npx playwright install chromium  # once per matching Playwright version
npm run test:browser
```

The deployment-script tests require Bash (Linux/WSL or an available Bash installation).
They replace npm and rsync with temporary local command fixtures, so they never upload files.
Each test runs a copy of the script in a temporary directory, so your own `deploy.env` is never
read. They check the configuration sources and their precedence, the root and directory guards,
dry runs, and stopping on failed builds/checks.

The output tests check public routes, canonicals, internal links/assets/fragments, download
boundaries, the empty release index, sitemap and local search files. Browser checks use
headless Chromium at desktop and mobile sizes; they check navigation, working search,
image loading, overflow and HTTP 404 responses. No OS input injection is used.

Repository checks still apply before a commit: `./gradlew test` / `./gradlew check` from
the repository root. Broker integration tests are unnecessary for website-only changes.

## Write a guide

Add a Markdown file under `src/content/docs/guides/`, for example:

```md
---
title: My guide
description: What the reader will learn.
---

## First step

Write the guide here.
```

Starlight renders the page, heading links, contents and code blocks. Keep one page title in
frontmatter and start the body at `##`. Add the guide to `sidebar` in `astro.config.mjs`.
Use root-relative links, such as `/guides/connections/`, so nested routes work on the static host.
Do not copy generated OpenWiki pages into public documentation; check product claims against
source and tests. Update the download checks if Windows binaries become publicly available.

## Publish release notes

The initial release collection is intentionally empty. Available artifacts are not enough
to establish release dates or release-note history.

Once a release is verified, create `src/content/releases/<version>.md` with:

```md
---
title: MQTT Discover <version>
description: A short description of this release.
version: <version>
date: YYYY-MM-DD
---

## Changes

Document verified changes.

## Known issues

Document applicable limitations.
```

Replace placeholders with real metadata. Astro validates the fields and creates
`/releases/<version>/`; the index sorts entries by date. Do not add an `#` title inside
the Markdown body. Historical notes must not imply the latest-run download directory
still hosts that version. The app's version continues to come only from `gradle.properties`;
there is no website-wide latest-version setting.

## Maintain downloads

`src/data/downloads.ts` contains an explicit snapshot of real filenames from the public
OneDev `SHA256SUMS`, checked on 2026-11-14. This is a set of artifact references, not a
second app version source. The public download and checksum URLs, all five Linux files,
source project, license and external legal links must be checked when preparing deployment.

OneDev's project site is mutable: a new Release run replaces its contents. Before deploying
the website, compare the package snapshot with that run's `SHA256SUMS`, verify each file
responds successfully, update `downloads.ts` and the checked-on date in `downloads.astro`
as needed, then rebuild and rerun tests. Do not invent Windows links before files exist.
The all-files link remains the fallback if a newer run changes filenames. Automatic updates
and immutable release hosting require a separate agreed release-pipeline change.

The website links to the matching checksum file instead of embedding checksum values or sizes.

## Branding and assets

- Shared styling: `src/styles/global.css`; Starlight theme: `src/styles/docs.css`.
- Wordmark and navigation: `src/components/`.
- Main pages and Starlight guides share `src/components/Header.astro` and the
  `--site-header-height` token, so branding and links stay aligned across navigation.
- Self-hosted Inter and JetBrains Mono assets were reused from the author's ArchLens site.
  Their license notices are retained under `public/fonts/`.
- The favicon reuses the app's existing icon. `public/images/workspace.png` is an actual
  headless Compose rendering with synthetic factory data and a temporary profile; no real
  user configuration, broker, passwords or logs were used. Its disconnected state is intentional.
- Cookie consent and the Google tag follow the reference sites as described below;
  their unrelated contact-form code is not included.

## Cookie consent and analytics

All pages, including Starlight guides and the error page, initialize `vanilla-cookieconsent`
through the shared footer. The configuration is in `src/cookieconsent-config.js`, with
styling in `src/styles/consent.css`. It uses the same GA4 Google tag ID as ArchLens and
dominikbreu.dev: **`G-N4J5QGY48M`**. This is a Google Analytics measurement ID, not a `GTM-`
container; the integration matches the supplied reference code.

The banner offers Accept all, Reject all and Manage preferences. Necessary consent is
read-only and analytics starts disabled. Visitors can reopen the dialog through
**Cookie preferences** in the footer. Stored choices are honored across navigation using
the site-specific `mqtt_discover_consent` cookie, independently of the main site's consent.

No Google script is loaded before analytics acceptance. Acceptance loads `gtag.js` once
per document; advertising consent remains denied. Withdrawal updates Google's consent
state, enables its measurement-ID disable flag and clears `_ga*`/`_gid` cookies on this
host and, on the production subdomain, the known parent `dominikbreu.dev`.
The privacy and imprint links point to the author's existing legal pages.

Browser tests use fresh contexts and intercept Google requests, including when testing the
local build under a simulated production hostname. No test traffic is sent to the property.
The tests verify consent, script loading and queued configuration; reporting in the real
Analytics account is outside those isolated checks.

## Host on the subdomain

The build output is `site/dist/`. Serve its **contents** as static files at the domain root;
do not deploy `node_modules/`, source files or a development server.

1. Run the checks above and review the production preview.
2. Copy `dist/` to the dedicated `/var/www/mqttdiscover` document root, using the script below
   or your usual deployment process.
3. Configure DNS for `mqtt-discover.dominikbreu.dev` and arrange its TLS certificate.
4. Adapt `hosting/apache.conf.example` to the server's document root and certificate paths.
5. Run the server's configuration check before enabling/reloading the virtual host.
6. Verify `/`, `/downloads/`, a nested guide, `/releases/`, and a nonexistent URL.
   The last must return HTTP 404 with the site's useful error page. Test guide search too.

The Apache example uses directory indexes and `ErrorDocument`; it does not rewrite missing
URLs to the homepage. Preserve `pagefind/`, `_astro/`, `fonts/`, and the sitemap files.
Use revalidation for HTML and stable asset URLs. Do not make the mutable app screenshot,
favicon or fonts immutable without changing their filenames when replacing them.

No DNS, server configuration, upload or deployment is performed by the website build.

### Deployment script

`deploy.sh` builds locally, checks the generated site, then mirrors `dist/` over SSH with
rsync. Bash, npm, rsync and working SSH access are required on the machine running it, and
rsync must be available on the server.

The script has no built-in server. Each setting comes from the option, else the environment,
else `site/deploy.env` (git-ignored; copy `deploy.env.example`):

| Setting | Option | Environment / `deploy.env` | Default |
|---|---|---|---|
| SSH destination (`user@host` or an `~/.ssh/config` alias) | `--host` | `DEPLOY_HOST` | none: required |
| Remote directory, ending in `/mqttdiscover` | `--dir` | `DEPLOY_DIR` | `/var/www/mqttdiscover` |

`deploy.env` holds only those two `KEY=value` lines (comments and quotes allowed); it is parsed,
not run as a shell script. A `root@` destination is refused unless `--allow-root` is given: use
a deploy user that can write only the site directory. An `~/.ssh/config` alias that logs in as
root cannot be detected.

From the repository root:

```sh
cp site/deploy.env.example site/deploy.env   # once, then edit it

# Build/check and preview the remote changes without changing remote files:
./site/deploy.sh --dry-run

# Build/check and deploy:
./site/deploy.sh

# One-off destination, overriding deploy.env:
./site/deploy.sh --host deploy@example.com --dir /srv/www/mqttdiscover
```

The script works from any current directory. `--delete` removes obsolete files **inside the
destination folder**, which must be an absolute path ending in `/mqttdiscover` without `.`
or `..` segments. It does not alter Apache, DNS or certificates. `robots.txt`, Pagefind and
other public assets are already in `dist/`, so they need no second upload.
