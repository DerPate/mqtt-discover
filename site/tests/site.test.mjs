import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const output = resolve(dirname(fileURLToPath(import.meta.url)), '../dist');
const origin = 'https://mqtt-discover.dominikbreu.dev';
const routes = ['/', '/downloads/', '/guides/', '/guides/getting-started/', '/guides/connections/', '/guides/topics-and-messages/', '/guides/publishing/', '/guides/troubleshooting/', '/releases/'];
const readPage = (route) => readFileSync(join(output, route, 'index.html'), 'utf8');

test('visitors can reach every public entry point with a canonical URL and one main heading', () => {
  assert.ok(existsSync(join(output, 'index.html')), 'Website output is missing; build the website first.');
  for (const route of routes) {
    const html = readPage(route);
    assert.equal((html.match(/<h1(?:\s|>)/g) ?? []).length, 1, `${route} must have one main heading`);
    assert.ok(html.includes(`href="${origin}${route}"`), `${route} needs its canonical URL`);
  }
  const notFound = readFileSync(join(output, '404.html'), 'utf8');
  assert.ok(notFound.includes('href="/guides/"'), '404 must offer a way back to the guides');
});

function htmlFiles(directory) {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name);
    return entry.isDirectory() ? htmlFiles(path) : entry.name.endsWith('.html') ? [path] : [];
  });
}

test('generated internal links, assets and heading fragments resolve on a static host', () => {
  assert.ok(existsSync(output), 'Website output is missing; build the website first.');
  const failures = [];
  for (const file of htmlFiles(output)) {
    const html = readFileSync(file, 'utf8');
    const route = file.slice(output.length).replace(/index\.html$/, '');
    for (const match of html.matchAll(/(?:href|src)="([^"\s]+)"/g)) {
      const raw = match[1].replaceAll('&amp;', '&');
      const url = new URL(raw, `${origin}${route}`);
      if (url.origin !== origin) continue;
      const path = decodeURIComponent(url.pathname);
      const target = join(output, path.endsWith('/') ? path + 'index.html' : path);
      if (!existsSync(target)) {
        failures.push(`${route} → ${url.pathname}`);
      } else if (url.hash && target.endsWith('.html')) {
        const id = decodeURIComponent(url.hash.slice(1));
        if (!readFileSync(target, 'utf8').includes(`id="${id}"`)) failures.push(`${route} → ${url.pathname}${url.hash}`);
      }
    }
  }
  assert.deepEqual(failures, []);
});

test('download links are the files of the release in release.json, and Windows only when it was attached', () => {
  const release = JSON.parse(readFileSync(resolve(output, '../src/data/release.json'), 'utf8'));
  const html = readPage('/downloads/');
  const links = [...html.matchAll(/href="([^"]+)"/g)].map((match) => match[1]);
  const linux = 'https://git.dominikbreu.dev/mqtt-discover/~sites/public/';
  assert.ok(links.includes(linux));
  assert.ok(links.includes(`${linux}SHA256SUMS`));
  const linuxLinks = links.filter((href) => /\.(AppImage|deb|rpm|zst|gz)$/.test(href));
  assert.deepEqual(linuxLinks.sort(), Object.values(release.linux.files).map((file) => linux + file).sort());
  assert.ok(html.includes(release.version), 'the page names the release version');
  const windowsLinks = links.filter((href) => /\.(msi|zip)$/.test(href));
  if (release.windows) {
    const github = `https://github.com/DerPate/mqtt-discover/releases/download/${release.tag}/`;
    assert.deepEqual(windowsLinks.sort(), Object.values(release.windows.files).map((file) => github + file).sort());
    assert.ok(links.includes(`${github}SHA256SUMS-windows`));
  } else {
    assert.deepEqual(windowsLinks, []);
  }
  assert.ok(links.includes('/guides/getting-started/#build-on-windows'), 'the source build stays available');
});

test('release index links to the generated release pages, including an empty collection', () => {
  const html = readPage('/releases/');
  const linked = [...new Set([...html.matchAll(/href="(\/releases\/[^"#]+)"/g)].map((match) => match[1]))].sort();
  const generated = readdirSync(join(output, 'releases'), { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && existsSync(join(output, 'releases', entry.name, 'index.html')))
    .map((entry) => `/releases/${entry.name}/`).sort();
  assert.deepEqual(linked, generated);
});

test('production output includes local documentation search and a sitemap', () => {
  assert.ok(existsSync(join(output, 'pagefind/pagefind.js')), 'Documentation search must be deployable with the static files');
  assert.ok(existsSync(join(output, 'sitemap-index.xml')), 'Public routes must be discoverable in a sitemap');
});

test('the CI image runs the lowest Node.js version package.json allows, so that minimum is the one tested', () => {
  const site = resolve(output, '..');
  const minimum = /^>=(\d+\.\d+\.\d+)$/.exec(JSON.parse(readFileSync(join(site, 'package.json'), 'utf8')).engines.node)?.[1];
  const image = /^FROM node:(\d+\.\d+\.\d+)-/m.exec(readFileSync(join(site, '../packaging/ci/site/Dockerfile'), 'utf8'))?.[1];
  assert.ok(minimum && image, 'engines.node must be >=X.Y.Z and the Dockerfile must use node:X.Y.Z-…');
  assert.equal(image, minimum);
});
