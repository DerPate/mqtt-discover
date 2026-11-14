import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const siteDirectory = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const script = join(siteDirectory, 'deploy.sh');

// Exercise the real shell script, replacing only commands that build or contact a server.
function deploy(args = [], failCommand = '') {
  const directory = mkdtempSync(join(tmpdir(), 'mqtt-discover-deploy-'));
  const commands = join(directory, 'bin');
  const log = join(directory, 'calls.jsonl');
  mkdirSync(commands);
  const fake = `#!/usr/bin/env node
import { appendFileSync } from 'node:fs';
import { basename } from 'node:path';
const command = basename(process.argv[1]);
const args = process.argv.slice(2);
appendFileSync(process.env.DEPLOY_TEST_LOG, JSON.stringify({ command, args, cwd: process.cwd() }) + '\\n');
if ([command, ...args].join(':') === process.env.DEPLOY_TEST_FAIL) process.exit(17);
`;
  // The command fixtures are ES modules independently of the caller's project.
  writeFileSync(join(commands, 'package.json'), '{"type":"module"}\n');
  for (const command of ['npm', 'rsync']) writeFileSync(join(commands, command), fake, { mode: 0o755 });
  try {
    const result = spawnSync('bash', [script, ...args], {
      cwd: directory,
      encoding: 'utf8',
      env: { ...process.env, PATH: `${commands}${delimiter}${process.env.PATH}`, DEPLOY_TEST_LOG: log, DEPLOY_TEST_FAIL: failCommand },
    });
    const calls = existsSync(log) ? readFileSync(log, 'utf8').trim().split('\n').map((line) => JSON.parse(line)) : [];
    return { ...result, calls };
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}

test('deployment builds and checks from the site directory before mirroring only static output', () => {
  const result = deploy();
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls, [
    { command: 'npm', args: ['run', 'build'], cwd: siteDirectory },
    { command: 'npm', args: ['test'], cwd: siteDirectory },
    { command: 'rsync', args: ['--archive', '--verbose', '--compress', '--delete', '--protect-args', '--', 'dist/', 'root@dominikbreu.de:/var/www/mqttdiscover/'], cwd: siteDirectory },
  ]);
});

test('deployment accepts an explicit host and dedicated mqttdiscover directory', () => {
  const result = deploy(['deploy@example.test', '/srv/www/mqttdiscover/']);
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.calls.at(-1).args.at(-1), 'deploy@example.test:/srv/www/mqttdiscover/');
});

test('dry run passes the non-writing option to rsync while still building and checking', () => {
  const result = deploy(['--dry-run', 'deploy@example.test']);
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls.map(({ command }) => command), ['npm', 'npm', 'rsync']);
  assert.ok(result.calls.at(-1).args.includes('--dry-run'));
  assert.equal(result.calls.at(-1).args.at(-1), 'deploy@example.test:/var/www/mqttdiscover/');
});

for (const command of ['npm:run:build', 'npm:test']) {
  test(`${command} failure prevents any upload`, () => {
    const result = deploy([], command);
    assert.equal(result.status, 17);
    assert.equal(result.calls.some(({ command }) => command === 'rsync'), false);
  });
}

test('an rsync failure is reported as a failed deployment', () => {
  const args = ['--archive', '--verbose', '--compress', '--delete', '--protect-args', '--', 'dist/', 'root@dominikbreu.de:/var/www/mqttdiscover/'];
  const result = deploy([], ['rsync', ...args].join(':'));
  assert.equal(result.status, 17);
});

test('deployment rejects a shared directory or traversal before building or syncing', () => {
  for (const destination of ['/', '/var/www/', 'mqttdiscover', '/var/www/../mqttdiscover', '/var/www/./mqttdiscover', '/var/www/mqttdiscover/..']) {
    const result = deploy(['deploy@example.test', destination]);
    assert.notEqual(result.status, 0, destination);
    assert.deepEqual(result.calls, [], destination);
  }
});

test('help performs no build or remote command', () => {
  const result = deploy(['--help']);
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls, []);
});
