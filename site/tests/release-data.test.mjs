import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { releaseData, run, securityFromReleaseNotes, waitForWindows } from '../scripts/release-data.mjs';

const linuxFiles = [
  'SHA256SUMS',
  'index.html',
  'mqtt-discover-0.1.0-1.x86_64.rpm',
  'mqtt-discover-0.1.0-linux-x64.tar.gz',
  'mqtt-discover-0.1.0-x86_64.AppImage',
  'mqtt-discover-0.1.0.r168.g595a8d1-1-x86_64.pkg.tar.zst',
  'mqtt-discover_0.1.0-1_amd64.deb',
];
const windowsAssets = ['mqtt-discover-0.1.0-windows-x64.zip', 'mqtt-discover-0.1.0.msi', 'SHA256SUMS-windows', ...linuxFiles];

test('Linux files come from the release directory, Windows files from the GitHub release of the tag', () => {
  assert.deepEqual(releaseData({ tag: 'v0.1.0', linuxFiles, windowsAssets }), {
    tag: 'v0.1.0',
    version: '0.1.0',
    linux: {
      directory: 'https://git.dominikbreu.dev/mqtt-discover/~sites/public/',
      checksums: 'SHA256SUMS',
      files: {
        appImage: 'mqtt-discover-0.1.0-x86_64.AppImage',
        deb: 'mqtt-discover_0.1.0-1_amd64.deb',
        rpm: 'mqtt-discover-0.1.0-1.x86_64.rpm',
        arch: 'mqtt-discover-0.1.0.r168.g595a8d1-1-x86_64.pkg.tar.zst',
        archive: 'mqtt-discover-0.1.0-linux-x64.tar.gz',
      },
    },
    windows: {
      release: 'https://github.com/DerPate/mqtt-discover/releases/tag/v0.1.0',
      directory: 'https://github.com/DerPate/mqtt-discover/releases/download/v0.1.0/',
      checksums: 'SHA256SUMS-windows',
      files: { zip: 'mqtt-discover-0.1.0-windows-x64.zip', msi: 'mqtt-discover-0.1.0.msi' },
    },
    security: false,
  });
});

test('a release is security-related only when its release notes say so', () => {
  assert.equal(releaseData({ tag: 'v0.1.0', linuxFiles, windowsAssets }).security, false);
  assert.equal(releaseData({ tag: 'v0.1.0', linuxFiles, windowsAssets, security: true }).security, true);
});

test('the security flag is read from the release-note frontmatter and defaults to false', () => {
  const notes = (extra) => `---\ntitle: MQTT Discover 0.1.0\ndescription: Fixes.\nversion: 0.1.0\n${extra}date: 2026-12-06\n---\n\n## Changes\n\nsecurity: true\n`;
  assert.equal(securityFromReleaseNotes(notes('security: true\n')), true);
  assert.equal(securityFromReleaseNotes(notes('security: false\n')), false);
  assert.equal(securityFromReleaseNotes(notes('')), false, 'a body line is not frontmatter');
  assert.equal(securityFromReleaseNotes(notes('security: true\n').replaceAll('\n', '\r\n')), true);
  // The same spellings YAML (and so the site's own schema) reads as true.
  assert.equal(securityFromReleaseNotes(notes('security: True\n')), true);
  assert.equal(securityFromReleaseNotes(notes('security: TRUE # CVE-2026-1\n')), true);
  assert.equal(securityFromReleaseNotes(notes("security: 'true'\n")), false, 'a quoted string is not a boolean');
  assert.equal(securityFromReleaseNotes('## No frontmatter\n\nsecurity: true\n'), false);
  assert.equal(securityFromReleaseNotes(undefined), false);
});

test('Windows is left out unless the ZIP, the MSI and their checksums are all attached', () => {
  for (const missing of ['mqtt-discover-0.1.0-windows-x64.zip', 'mqtt-discover-0.1.0.msi', 'SHA256SUMS-windows']) {
    const assets = windowsAssets.filter((name) => name !== missing);
    assert.equal(releaseData({ tag: 'v0.1.0', linuxFiles, windowsAssets: assets }).windows, null, missing);
  }
  assert.equal(releaseData({ tag: 'v0.1.0', linuxFiles, windowsAssets: [] }).windows, null);
});

test('installer names carry only the numeric core of a pre-release version', () => {
  const files = linuxFiles.map((name) => name.replace('0.1.0-x86_64', '0.2.0-rc.1-x86_64').replace('0.1.0-linux', '0.2.0-rc.1-linux').replaceAll('0.1.0', '0.2.0'));
  const assets = ['mqtt-discover-0.2.0-rc.1-windows-x64.zip', 'mqtt-discover-0.2.0.msi', 'SHA256SUMS-windows'];
  const data = releaseData({ tag: 'v0.2.0-rc.1', linuxFiles: files, windowsAssets: assets });
  assert.equal(data.version, '0.2.0-rc.1');
  assert.equal(data.linux.files.appImage, 'mqtt-discover-0.2.0-rc.1-x86_64.AppImage');
  assert.equal(data.linux.files.deb, 'mqtt-discover_0.2.0-1_amd64.deb');
  assert.equal(data.windows.files.msi, 'mqtt-discover-0.2.0.msi');
});

test('a missing tag, a tag that is not a version, or a missing Linux file fails instead of publishing a broken link', () => {
  for (const tag of ['', 'main', '0.1.0', 'v0.1']) {
    assert.throws(() => releaseData({ tag, linuxFiles, windowsAssets }), /tag/);
  }
  for (const missing of linuxFiles.filter((name) => name !== 'index.html')) {
    assert.throws(() => releaseData({ tag: 'v0.1.0', linuxFiles: linuxFiles.filter((name) => name !== missing), windowsAssets }), /release directory/);
  }
  const twoArch = [...linuxFiles, 'mqtt-discover-0.1.0.r169.gabcdef0-1-x86_64.pkg.tar.zst'];
  assert.throws(() => releaseData({ tag: 'v0.1.0', linuxFiles: twoArch, windowsAssets }), /Arch/);
  const debugOnly = [...linuxFiles.filter((name) => !name.endsWith('.zst')), 'mqtt-discover-debug-0.1.0.r168.g595a8d1-1-x86_64.pkg.tar.zst'];
  assert.throws(() => releaseData({ tag: 'v0.1.0', linuxFiles: debugOnly, windowsAssets }), /Arch/);
});

function github(responses) {
  const calls = [];
  const fetch = async (url, options) => {
    calls.push({ url, headers: options?.headers ?? {} });
    const next = responses.length > 1 ? responses.shift() : responses[0];
    if (next === 404) return { ok: false, status: 404, json: async () => ({}) };
    return { ok: true, status: 200, json: async () => ({ assets: next.map((name) => ({ name })) }) };
  };
  return { fetch, calls };
}

test('waiting polls the public release without credentials until the Windows files are attached', async () => {
  const { fetch, calls } = github([404, linuxFiles, windowsAssets]);
  const slept = [];
  const names = await waitForWindows({ tag: 'v0.1.0', fetch, sleep: async (s) => slept.push(s), waitSeconds: 600, intervalSeconds: 30, log: () => {} });
  assert.deepEqual(names, windowsAssets);
  assert.deepEqual(slept, [30, 30]);
  assert.equal(calls.length, 3);
  for (const call of calls) {
    assert.equal(call.url, 'https://api.github.com/repos/DerPate/mqtt-discover/releases/tags/v0.1.0');
    assert.equal(Object.keys(call.headers).some((name) => name.toLowerCase() === 'authorization'), false);
  }
});

test('waiting gives up after the time limit and returns what is attached', async () => {
  const { fetch, calls } = github([linuxFiles]);
  const logged = [];
  const names = await waitForWindows({ tag: 'v0.1.0', fetch, sleep: async () => {}, waitSeconds: 90, intervalSeconds: 30, log: (line) => logged.push(line) });
  assert.deepEqual(names, linuxFiles);
  assert.equal(calls.length, 4);
  assert.match(logged.at(-1), /Windows/);
});

test('every poll that finds no Windows files says what it waits for, so the step does not look hung', async () => {
  const { fetch } = github([linuxFiles]);
  const logged = [];
  await waitForWindows({ tag: 'v0.1.0', fetch, sleep: async () => {}, waitSeconds: 90, intervalSeconds: 30, log: (line) => logged.push(line) });
  const waits = logged.filter((line) => line.startsWith('Waiting'));
  assert.equal(waits.length, 3, logged.join('\n'));
  assert.match(waits[0], /mqtt-discover-0\.1\.0-windows-x64\.zip.*mqtt-discover-0\.1\.0\.msi.*SHA256SUMS-windows/);
  assert.match(waits[0], /0 of 90 s/);
  assert.match(waits[2], /60 of 90 s/);
});

test('missing Linux files fail at once, before any wait for Windows', async () => {
  const directory = mkdtempSync(join(tmpdir(), 'mqtt-discover-release-data-'));
  try {
    for (const name of linuxFiles) writeFileSync(join(directory, name), '');
    const { fetch, calls } = github([[]]);
    const slept = [];
    const args = ['--tag', 'v0.1.1', '--linux-dir', directory, '--out', join(directory, 'release.json'), '--wait-seconds', '1200'];
    await assert.rejects(run(args, { fetch, sleep: async (s) => slept.push(s), log: () => {} }), /mqtt-discover-0\.1\.1-x86_64\.AppImage is missing/);
    assert.equal(calls.length, 0);
    assert.deepEqual(slept, []);
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});

test('a GitHub error is not fatal: the page is built without Windows', async () => {
  const fetch = async () => { throw new Error('network down'); };
  const names = await waitForWindows({ tag: 'v0.1.0', fetch, sleep: async () => {}, waitSeconds: 0, intervalSeconds: 30, log: () => {} });
  assert.deepEqual(names, []);
});

test('the command writes the data file the downloads page reads', async () => {
  const directory = mkdtempSync(join(tmpdir(), 'mqtt-discover-release-data-'));
  try {
    const release = join(directory, 'release');
    mkdirSync(release);
    for (const name of linuxFiles) writeFileSync(join(release, name), '');
    const notes = join(directory, 'notes');
    mkdirSync(notes);
    const out = join(directory, 'release.json');
    const publicOut = join(directory, 'public-release.json');
    const { fetch } = github([windowsAssets]);
    const args = ['--tag', 'v0.1.0', '--linux-dir', release, '--out', out, '--public-out', publicOut, '--notes-dir', notes, '--wait-seconds', '0'];
    await run(args, { fetch, sleep: async () => {}, log: () => {} });
    const data = JSON.parse(readFileSync(out, 'utf8'));
    assert.equal(data.tag, 'v0.1.0');
    assert.equal(data.windows.files.zip, 'mqtt-discover-0.1.0-windows-x64.zip');
    assert.equal(data.security, false, 'a release without notes is an ordinary release');
    assert.equal(readFileSync(publicOut, 'utf8'), readFileSync(out, 'utf8'));
    writeFileSync(join(notes, '0.1.0.md'), '---\ntitle: MQTT Discover 0.1.0\nversion: 0.1.0\nsecurity: true\n---\n');
    await run(args, { fetch: github([windowsAssets]).fetch, sleep: async () => {}, log: () => {} });
    assert.equal(JSON.parse(readFileSync(out, 'utf8')).security, true);
    assert.equal(JSON.parse(readFileSync(publicOut, 'utf8')).security, true);
    await assert.rejects(run(['--linux-dir', release, '--out', out], { fetch, sleep: async () => {}, log: () => {} }), /tag/);
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
});

test('the committed data file is valid release data', () => {
  const data = JSON.parse(readFileSync(new URL('../src/data/release.json', import.meta.url), 'utf8'));
  const files = [...Object.values(data.linux.files), data.linux.checksums, 'index.html'];
  const assets = data.windows ? [...Object.values(data.windows.files), data.windows.checksums] : [];
  assert.deepEqual(releaseData({ tag: data.tag, linuxFiles: files, windowsAssets: assets, security: data.security }), data);
  assert.equal(typeof data.security, 'boolean');
});

test('the public endpoint the app checks is the same data as the downloads page', () => {
  const page = readFileSync(new URL('../src/data/release.json', import.meta.url), 'utf8');
  const endpoint = readFileSync(new URL('../public/release.json', import.meta.url), 'utf8');
  assert.equal(endpoint, page);
});
