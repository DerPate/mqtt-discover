#!/usr/bin/env node
// Writes src/data/release.json, the release the downloads page links to (site/README.md, "Maintain downloads").
// Linux files are read from the Release job's build/release directory, which OneDev publishes as the downloads
// directory. Windows files stay on the GitHub release of the tag (D31) and are linked, never copied; they are listed
// only once the Windows workflow has attached them, so the page names no file that does not exist.
// The same data is written to public/release.json, the endpoint the app checks for a newer release. Its security flag
// comes from the release note of the tag (frontmatter `security: true`); without one it is false.
// Usage: node scripts/release-data.mjs --tag vX.Y.Z --linux-dir ../build/release [--out src/data/release.json]
//        [--public-out public/release.json] [--notes-dir src/content/releases] [--wait-seconds 0]
//        [--interval-seconds 30]
// The GitHub API is read without credentials: this runs next to npm packages, which must not see any token.
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';

const linuxDirectory = 'https://git.dominikbreu.dev/mqtt-discover/~sites/public/';
const repository = 'DerPate/mqtt-discover';
const tagPattern = /^v((0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*))(-[0-9A-Za-z.-]+)?$/;

function versionOf(tag) {
  const match = tagPattern.exec(tag ?? '');
  if (!match) throw new Error(`The tag must be a release tag such as v1.2.3, got "${tag ?? ''}".`);
  // Installers (DEB, RPM, MSI) carry only the numeric core (docs/release/README.md).
  return { version: tag.slice(1), core: match[1] };
}

function linuxPackages(version, core, files) {
  const expect = (name) => {
    if (!files.includes(name)) throw new Error(`${name} is missing from the release directory.`);
    return name;
  };
  // The Arch version carries the commit (X.Y.Z.rN.gHASH), so it is found, not predicted.
  const arch = files.filter((name) => name.startsWith('mqtt-discover-') && !name.startsWith('mqtt-discover-debug-') && name.endsWith('-x86_64.pkg.tar.zst'));
  if (arch.length !== 1) throw new Error(`Expected one Arch package in the release directory, found ${arch.length}.`);
  expect('SHA256SUMS');
  return {
    appImage: expect(`mqtt-discover-${version}-x86_64.AppImage`),
    deb: expect(`mqtt-discover_${core}-1_amd64.deb`),
    rpm: expect(`mqtt-discover-${core}-1.x86_64.rpm`),
    arch: arch[0],
    archive: expect(`mqtt-discover-${version}-linux-x64.tar.gz`),
  };
}

// True only when the frontmatter of a release note says `security: true`; anything else is an ordinary release.
export function securityFromReleaseNotes(markdown) {
  const frontmatter = /^---\r?\n([\s\S]*?)\r?\n---(\r?\n|$)/.exec(markdown ?? '');
  if (!frontmatter) return false;
  // Accepts what YAML reads as the boolean true (any letter case, an optional comment), like the site's schema does.
  return frontmatter[1].split(/\r?\n/).some((line) => /^security:\s*true\s*(#.*)?$/i.test(line));
}

export function releaseData({ tag, linuxFiles, windowsAssets, security = false }) {
  const { version, core } = versionOf(tag);
  const zip = `mqtt-discover-${version}-windows-x64.zip`;
  const msi = `mqtt-discover-${core}.msi`;
  const windowsComplete = [zip, msi, 'SHA256SUMS-windows'].every((name) => windowsAssets.includes(name));
  return {
    tag,
    version,
    linux: { directory: linuxDirectory, checksums: 'SHA256SUMS', files: linuxPackages(version, core, linuxFiles) },
    windows: windowsComplete
      ? {
          release: `https://github.com/${repository}/releases/tag/${tag}`,
          directory: `https://github.com/${repository}/releases/download/${tag}/`,
          checksums: 'SHA256SUMS-windows',
          files: { zip, msi },
        }
      : null,
    security,
  };
}

async function releaseAssets(tag, fetch) {
  const response = await fetch(`https://api.github.com/repos/${repository}/releases/tags/${tag}`, {
    headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'mqtt-discover-release-data' },
  });
  if (response.status === 404) return [];
  if (!response.ok) throw new Error(`GitHub answered ${response.status}.`);
  return (await response.json()).assets.map((asset) => asset.name);
}

// Returns the asset names of the tag's GitHub release, waiting up to waitSeconds for the Windows files.
// Never fails: without an answer the page is built without Windows downloads.
export async function waitForWindows({ tag, fetch, sleep, waitSeconds, intervalSeconds, log }) {
  const { version, core } = versionOf(tag);
  const needed = [`mqtt-discover-${version}-windows-x64.zip`, `mqtt-discover-${core}.msi`, 'SHA256SUMS-windows'];
  let names = [];
  for (let waited = 0; ; waited += intervalSeconds) {
    try {
      names = await releaseAssets(tag, fetch);
    } catch (error) {
      log(`Could not read the GitHub release ${tag}: ${error.message}`);
    }
    if (needed.every((name) => names.includes(name))) return names;
    if (waited + intervalSeconds > waitSeconds) break;
    log(`Waiting for ${needed.join(', ')} on the GitHub release ${tag} (${waited} of ${waitSeconds} s).`);
    await sleep(intervalSeconds);
  }
  log(`The Windows files of ${tag} are not attached yet; the downloads page is built without Windows.`);
  return names;
}

function options(args) {
  const values = {
    out: 'src/data/release.json',
    'public-out': 'public/release.json',
    'notes-dir': 'src/content/releases',
    'wait-seconds': '0',
    'interval-seconds': '30',
  };
  for (let i = 0; i < args.length; i += 2) {
    const name = args[i]?.replace(/^--/, '');
    if (!['tag', 'linux-dir', 'out', 'public-out', 'notes-dir', 'wait-seconds', 'interval-seconds'].includes(name) || args[i + 1] === undefined) {
      throw new Error(`Unknown option or missing value: ${args[i]}`);
    }
    values[name] = args[i + 1];
  }
  if (!values['linux-dir']) throw new Error('--linux-dir is required.');
  return values;
}

export async function run(args, { fetch, sleep, log }) {
  const values = options(args);
  const linuxFiles = readdirSync(values['linux-dir']);
  // Checks the tag and the Linux files first, so a mismatch fails now instead of after the wait for Windows.
  releaseData({ tag: values.tag, linuxFiles, windowsAssets: [] });
  const windowsAssets = await waitForWindows({
    tag: values.tag,
    fetch,
    sleep,
    waitSeconds: Number(values['wait-seconds']),
    intervalSeconds: Number(values['interval-seconds']),
    log,
  });
  const notes = join(values['notes-dir'], `${versionOf(values.tag).version}.md`);
  const security = existsSync(notes) && securityFromReleaseNotes(readFileSync(notes, 'utf8'));
  const data = releaseData({ tag: values.tag, linuxFiles, windowsAssets, security });
  const json = `${JSON.stringify(data, null, 2)}\n`;
  writeFileSync(values.out, json);
  writeFileSync(values['public-out'], json);
  log(`Wrote ${values.out} and ${values['public-out']}: ${data.tag}, Windows ${data.windows ? 'linked' : 'not listed'}, security ${data.security}.`);
  return data;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  run(process.argv.slice(2), { fetch, sleep: (seconds) => delay(seconds * 1000), log: (line) => console.log(line) }).catch((error) => {
    console.error(error.message);
    process.exit(1);
  });
}
