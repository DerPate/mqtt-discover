# MQTT Discover website

Date: 2026-11-14
Status: Visual design and scope approved 2026-11-14. User requested existing Astro
documentation support; implementation uses Starlight for guides.

## Intent and confirmed requirements

Give MQTT Discover a small public home that fits the author's existing websites.
Help visitors understand the app, download it, learn how to use it, and read release notes
without navigating OneDev's build interface.

- Domain: `mqtt-discover.dominikbreu.dev`, confirmed by the user.
- The user will configure the domain when the site is ready.
- Content: introduction, extended how-to documentation, release notes, download links.
- Visual references: `/home/dominik/archlens/site` and
  `/home/dominik/dominikbreu.dev`. Both use Astro and static output.

The user approved the preview and scope, then requested existing Markdown documentation
support instead of building our own. The implementation choices below follow that steering.

## Approaches

1. **Custom Astro pages and custom guide infrastructure.** Maximum control over the
   preview, but sidebar, contents navigation and search would need separate implementation.
2. **Custom Astro pages with Starlight guides (selected following user steering).** Keep
   the approved homepage/downloads design and let Starlight supply Markdown routing,
   sidebar, contents navigation, code blocks and local Pagefind search under `/guides/`.
   Theme its existing components; do not reimplement its documentation behavior.

Astro's built-in content collections handle authored release notes separately. Starlight's
manual-setup guide documents mounting guides in `src/content/docs/guides/` alongside
custom Astro pages: <https://starlight.astro.build/manual-setup/>.

## Scope

- Static Astro project in this repository's `site/` directory, built separately from Gradle.
- English content, matching both reference sites.
- Custom shared branding, homepage, downloads page and release pages; Starlight guide layout.
- Markdown guides and release notes with metadata validated at build time.
- Responsive layouts, semantic HTML, visible keyboard focus, reduced-motion support.
- Self-hosted Inter and JetBrains Mono, retaining their license files.
- Consent-gated Google Analytics using the reference sites' Google tag ID `G-N4J5QGY48M`
  and `vanilla-cookieconsent` (user follow-up, 2026-11-14).
- Static deployment files and instructions for the user's web host; no publication or DNS changes.

No account system, CMS, contact form, live broker connection, or download proxy.
No change to the desktop app, packaging formats, release-tag policy, or existing artifact host.
No invented performance claims, release dates, historical release notes, or download availability.

## Visual direction

Use the personal homepage's readable Inter body text and calm blue/teal accents, combined
with ArchLens's precise spacing, subtle background grid, and technical monospace details.
The site remains dark, as both supplied references do. Keep corners modest and borders thin.

Proposed tokens: background `#0b1018`, panel `#121b27`, primary text `#e2e8f0`,
secondary text `#a8b5c8`, blue `#89b4fa`, teal `#94e2d5`, border `#293649`.
JetBrains Mono is for topics, payload examples, commands and version metadata.
Use Inter for prose, headings and navigation; readable article width about 72 characters.

The shared header wordmark pairs the existing app signal icon with `mqttdiscover` text
(user request, 2026-11-14). Keep them aligned as one home link, with a decorative 32px icon
and the existing blue `discover` accent. Reuse the current SVG; this does not settle the
open design of a replacement app icon. The combined mark must fit the mobile documentation
header alongside search, down to 320px viewport width.

Main pages and guides use the same persistent header and shared alignment (navigation-jump
fix requested 2026-11-14). Its total height is 85px on desktop and 123px below 800px.
Keep the wordmark and primary links in the same positions when navigating between layouts.
Reserve space for Starlight's compact, accessibly named search control and mobile menu;
show the duplicate Source link in the footer on mobile. The documentation sidebar and
contents still use Starlight's components and the shared header-height token.

A homepage screenshot must come from
the actual app with synthetic, non-sensitive data. Do not run desktop automation or use
the user's real profiles or logs to capture it. Headless rendering or a user-supplied image
is suitable. The concept preview explicitly labels its screenshot placeholder.

## Routes and content

| Route | Purpose |
| --- | --- |
| `/` | Brief introduction, app screenshot, Downloads and Getting started actions, capabilities, guide entry points |
| `/downloads/` | Package choices, runtime requirements, installation commands, checksum link, availability |
| `/guides/` | Guide index and reading order |
| `/guides/getting-started/` | Install, create a profile, connect, subscribe, inspect and publish a first message |
| `/guides/connections/` | TCP/WebSocket, MQTT versions, TLS/mTLS, trust and client identity |
| `/guides/topics-and-messages/` | Filters, topic tree, history, JSON/text, search, large-payload limits |
| `/guides/publishing/` | Publish, QoS, retain, MQTT 5 properties, copying messages and clearing retained messages |
| `/guides/troubleshooting/` | Connection errors, certificate issues, diagnostics and logs |
| `/releases/` | Release-note index; honest empty state if there are no verified releases to document |
| `/releases/<version>/` | Authored changes, known issues, related guides and verified release references |
| `/404.html` | Useful links back to downloads and guides |

Header: wordmark, Downloads, Guides, Release notes, Source. Home is the wordmark link.
Footer: author homepage, source, BSD-3-Clause license, and links to the author's existing
legal pages, plus Cookie preferences to reopen the consent dialog. Verify those destinations
before implementation; reuse the requested consent integration without copying unrelated
contact-form code or making new legal claims.

## Cookie consent and Google tag

The user requested the same consent setup and tracking ID as ArchLens and dominikbreu.dev.
Both references load the GA4 Google tag `G-N4J5QGY48M` through `gtag.js`; neither supplied
configuration contains a `GTM-` container ID. Reuse that existing integration.

- Use the same English consent text, bottom-left box, equal-width action buttons and
  preferences dialog, with the site's dark blue theme.
- Necessary consent is read-only; analytics is off until accepted. Provide Accept all,
  Reject all and Manage preferences, plus a shared footer control on main pages and guides.
- Load the Google script only after analytics acceptance. Honor stored choices on subsequent
  pages and initialize the tag once per document, including Starlight routes.
- Keep advertising storage, advertising user data and personalization denied. On withdrawal,
  deny analytics storage and set Google's documented measurement-ID disable flag.
- Clear `_ga*` and `_gid` cookies on withdrawal, including their parent-domain variants on
  `dominikbreu.dev`, where the shared Google tag may have placed them.
- Use CookieConsent's persistence with the site-specific `mqtt_discover_consent` cookie
  so an inherited main-site consent cookie cannot override this site's choices. Do not provision or alter
  the Google Analytics account or deploy the site as part of preparing this integration.
- Browser tests intercept Google requests; they verify gating and configuration without
  sending test page views to the real property.

Homepage order:

1. Headline: "Make sense of your MQTT traffic."
2. Plain introduction: a desktop client for inspecting and publishing MQTT messages.
3. Two actions: "Downloads" and "Getting started".
4. Wide app screenshot with a useful text alternative.
5. Brief capabilities: topic browsing, payload inspection, publishing, connection security.
6. Practical guide entry points and a release-notes link.

Guide pages use Starlight's left navigation, central article, on-page contents list and
local search. At narrow widths use its built-in mobile controls. Include headings,
code examples and contextual links. Prose must be checked against source and tests;
the technical design spec and master plan are not the public user guide.

## Downloads and release accuracy

The current Release job publishes files, `SHA256SUMS` and a generated `index.html` to
`https://git.dominikbreu.dev/mqtt-discover/~sites/public/`.
The script describes this as the latest Release run, including manually started runs;
it is not evidence of immutable per-version hosting or of the latest stable release.

For the initial site:

- Provide a polished explanation of available package formats and installation steps.
- Link clearly to the existing OneDev download directory and its checksum file.
- Do not construct direct artifact URLs, embed checksum values, show sizes, or promise a
  current version until those exact artifacts have been verified. The first site must work
  without new release-pipeline automation or runtime API access.
- If exact file links are added during implementation, verify their existence and label
  their version/availability honestly; keep the directory as a fallback. A versioned release
  page must never imply that the mutable directory still serves its historical binaries.
- Explain that generic Linux packages bundle Java, while Arch uses system Java 25.
- List Windows downloads only when actual published files are verified. Otherwise show the
  supported source-build route and explain that no Windows download is currently listed.
- Keep the app version source in `gradle.properties`. Do not introduce a separate global
  latest-version constant for the website. Historical release-note versions are document
  metadata, not a replacement app version source.
- Author release notes from verified release records and source changes. Existing docs
  contain stale status statements; do not copy them as current release facts.

Update 2026-11-28: automatic website updates were agreed as D32 in the master plan
(`site/README.md`, "Maintain downloads" and "Automatic deployment"); the rest of this
paragraph still applies to a release catalog and immutable historical downloads.

A machine-readable release catalog, immutable historical downloads and automatic website
updates are follow-up work requiring an agreed publication contract. They are not silently
added to the existing open D17 release decisions.

## Implementation boundaries and hosting

Use reference sites for patterns, selected reusable assets and the explicitly requested
consent integration, not a wholesale copy of unrelated contact or product-specific code. Dependencies must be selected and
verified when implementation starts; the reference package versions are not assumed current.

Astro emits a static `site/dist/` with directory-style routes. Set the canonical origin to
`https://mqtt-discover.dominikbreu.dev`, with page-specific metadata, sitemap and robots file.
Keep site generation independent of broker access and app configuration.

Prepare deployment instructions and an example Apache virtual host for static files, based
on the author's supplied Apache reference. It must support directory indexes and a real
404, without a catch-all rewrite to the homepage. TLS certificate paths and the final server
document root remain placeholders for the user's setup. Build output can be copied to that
document root. Following the user's deployment-script request (2026-11-14), provide a manual
`site/deploy.sh` adapted from the author's existing scripts. It defaults to
`root@dominikbreu.de:/var/www/mqttdiscover`, builds and checks before syncing only `dist/`,
and accepts a host/path override plus `--dry-run`. Mirror deletions are limited to a dedicated
absolute `mqttdiscover` directory. The Apache example uses that same folder. Preparing and
testing the script does not authorize running an upload or changing the server, DNS or TLS.

## Verification and acceptance

- Test content schemas and meaningful behavior first when implementation begins.
- Build the site, check generated internal links and page metadata, and validate package
  claims and external download destinations before calling the site ready.
- Check responsive navigation, guide navigation, keyboard access and code-block overflow.
  Headless browser checks are allowed; OS input injection is not.
- Prefer focused site checks. Repository-required full tests and `check` must pass before
  an implementation commit; broker integration tests are needed only if those code paths change.
- A clean static build must be usable without a Node server on the host.
- The user can review the site locally before configuring the domain.

## Left to the builder

Component boundaries, exact breakpoints, Markdown schema details, modest spacing changes,
and the best existing headless screenshot path are implementation choices. Preserve the
approved visual direction and navigation. Bring back changes to scope, release policy,
or claims that cannot be grounded in source or verified artifacts.
