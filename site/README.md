# MQTT Discover website

Static website for `https://mqtt-discover.dominikbreu.dev`. Custom Astro pages provide
the homepage, downloads and release notes; [Starlight](https://starlight.astro.build/)
provides Markdown guides, navigation, code blocks, table of contents and local Pagefind search.
No Node server, broker connection, account or remote search service is needed in production.

## Develop and preview

Requires Node.js **26.12.1 or newer** (the version the CI image runs) and npm. From this directory:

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

Release notes are written for tagged releases only; changes that are not released yet stay
in the repository's [`CHANGELOG.md`](../CHANGELOG.md) under "Unreleased". When a release is
verified, move its section there under the new version and create `src/content/releases/<version>.md` with:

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

When the release fixes a security issue, add `security: true` to the frontmatter. The app then
labels its update hint **Security update** instead of **Update available**; without the field the
release is an ordinary one (`security` defaults to `false`).

Replace placeholders with real metadata. Astro validates the fields and creates
`/releases/<version>/`; the index sorts entries by date. Do not add an `#` title inside
the Markdown body. Historical notes must not imply the latest-run download directory
still hosts that version. The app's version continues to come only from `gradle.properties`;
there is no website-wide latest-version setting.

## Maintain downloads

The downloads page links the release in `src/data/release.json`, which
`scripts/release-data.mjs` writes (D32 in the master plan). `downloads.ts` turns it into the
package cards. The file is release data taken from the tag, not a second app version source.

- **Linux** links point to the Release run's files in the OneDev downloads directory. The
  script reads the names from `build/release` and fails if a package or `SHA256SUMS` is missing,
  so the page never links a file that run did not publish.
- **Windows** files stay on the GitHub release of the tag. They are linked, never copied to the
  server, and listed only when the ZIP, the MSI and `SHA256SUMS-windows` are all attached.
  Otherwise the page shows the build-from-source route. The script reads the public GitHub API
  without a token, because it runs next to npm packages.

The script writes the same JSON to `public/release.json`, served as
`https://mqtt-discover.dominikbreu.dev/release.json`. The app reads it at most once a day to
show its update hint; besides the release fields it carries `security`, copied from the release
note of the tag (`src/content/releases/<version>.md`, false when the note or the field is missing).
Keep both files identical; a test checks it.

The OneDev Release job runs the script for each `v*` tag, builds and checks the site, and deploys
it (see "Automatic deployment"). The committed `release.json` is the last release, so local
builds and `./site/deploy.sh` show it too. To regenerate it by hand from a release directory:

```sh
node scripts/release-data.mjs --tag vX.Y.Z --linux-dir ../build/release --wait-seconds 0
```

OneDev's project site is mutable: a new Release run replaces its contents, and the website is
redeployed in the same run. The all-files link stays as the fallback. The website links the
matching checksum files instead of embedding checksum values or sizes.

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

`--no-build` skips `npm run build` and `npm test` and mirrors the existing `dist/`. The guards
above still apply. CI uses it to keep the deploy key away from npm.

### Automatic deployment

For each `v*` tag the OneDev Release job deploys the website after the release (D32):

1. **website**: `npm ci --offline`, `scripts/release-data.mjs`, `npm run build`, `npm test`.
   This step runs third-party npm code and holds **no secret**.
2. **deploy website**: writes the deploy key to a temporary file and runs only
   `site/deploy.sh --no-build`, so only rsync and ssh see the key.

Both steps use the `ci:site-2` image (`packaging/ci/site/Dockerfile`). GitHub has no access to
the server; Windows files are linked from the GitHub release, never synced back.

Steps in one job share the workspace, so code from step 1 could change what step 2 runs. The
real limit is on the server: the key may only run rsync, and only into the site folder.
Set this up once:

1. A deploy user that can write only the site folder:
   ```sh
   sudo useradd --create-home --shell /bin/sh mqttdiscover-deploy
   sudo chown -R mqttdiscover-deploy: /var/www/mqttdiscover
   ```
   The user needs no write access anywhere else under `/var/www`, and no sudo.
2. A key pair for OneDev, made on your machine: `ssh-keygen -t ed25519 -N '' -C onedev-mqtt-discover -f mqttdiscover-deploy`.
3. In `~mqttdiscover-deploy/.ssh/authorized_keys` on the server, the public key behind a forced
   `rrsync` (shipped with rsync 3.2.4 and newer as `/usr/bin/rrsync`, needs python3; older
   distributions keep it under `/usr/share/doc/rsync/scripts/`):
   ```
   command="/usr/bin/rrsync -wo /var/www",restrict ssh-ed25519 AAAA… onedev-mqtt-discover
   ```
   `restrict` disables the shell, port forwarding and agent forwarding. `-wo` allows uploads
   only. rrsync takes paths relative to `/var/www`, which is why the job passes
   `DEPLOY_DIR=/mqttdiscover`. File ownership keeps the key out of the other sites there.
4. The server's host key, checked against `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`
   on the server: `ssh-keyscan -t ed25519 <host>`.
5. OneDev job secrets for this project:

   | Secret | Value |
   |---|---|
   | `website-deploy-key` | the private key file `mqttdiscover-deploy` |
   | `website-deploy-known-hosts` | the `ssh-keyscan` line |
   | `website-deploy-host` | `mqttdiscover-deploy@<host>` |

   If you limit the secrets to branches, check that tag builds still receive them.

Check it by hand before the next tag: `ssh -i mqttdiscover-deploy mqttdiscover-deploy@<host>`
must not open a shell. `RSYNC_RSH='ssh -i mqttdiscover-deploy' DEPLOY_HOST=mqttdiscover-deploy@<host> DEPLOY_DIR=/mqttdiscover ./site/deploy.sh --dry-run`
must list the site files without changing anything.
