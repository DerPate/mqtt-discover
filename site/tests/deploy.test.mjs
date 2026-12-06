import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { delimiter, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const siteDirectory = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const rsyncOptions = ['--archive', '--verbose', '--compress', '--delete', '--omit-dir-times', '--chmod=D755,F644'];

// Exercise a copy of the real shell script, so its own deploy.env is a temporary file and never the developer's.
// Only the commands that build or contact a server are replaced.
function deploy(args = [], { config, env = {}, failCommand = '' } = {}) {
  const directory = mkdtempSync(join(tmpdir(), 'mqtt-discover-deploy-'));
  const site = join(directory, 'site');
  const commands = join(directory, 'bin');
  const log = join(directory, 'calls.jsonl');
  mkdirSync(site);
  mkdirSync(commands);
  copyFileSync(join(siteDirectory, 'deploy.sh'), join(site, 'deploy.sh'));
  if (config !== undefined) writeFileSync(join(site, 'deploy.env'), config);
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
  const inherited = { ...process.env };
  delete inherited.DEPLOY_HOST;
  delete inherited.DEPLOY_DIR;
  try {
    const result = spawnSync('bash', [join(site, 'deploy.sh'), ...args], {
      cwd: directory,
      encoding: 'utf8',
      env: { ...inherited, PATH: `${commands}${delimiter}${process.env.PATH}`, DEPLOY_TEST_LOG: log, DEPLOY_TEST_FAIL: failCommand, ...env },
    });
    const calls = existsSync(log) ? readFileSync(log, 'utf8').trim().split('\n').map((line) => JSON.parse(line)) : [];
    return { ...result, site, siteFiles: readdirSync(site).sort(), calls };
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
}

function destination(result) {
  return result.calls.at(-1).args.at(-1);
}

function assertRefused(result, message) {
  assert.equal(result.status, 2, result.stderr);
  assert.deepEqual(result.calls, [], 'nothing is built or synchronized');
  if (message) assert.match(result.stderr, message);
}

test('deployment builds and checks from the site directory before mirroring only static output', () => {
  const result = deploy([], { config: 'DEPLOY_HOST=deploy@example.test\n' });
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls, [
    { command: 'npm', args: ['run', 'build'], cwd: result.site },
    { command: 'npm', args: ['test'], cwd: result.site },
    { command: 'rsync', args: [...rsyncOptions, '--', 'dist/', 'deploy@example.test:/var/www/mqttdiscover/'], cwd: result.site },
  ]);
});

test('--no-build only mirrors the existing output, so CI can build in a step that holds no deploy key', () => {
  const result = deploy(['--no-build', '--host', 'deploy@example.test']);
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls, [
    { command: 'rsync', args: [...rsyncOptions, '--', 'dist/', 'deploy@example.test:/var/www/mqttdiscover/'], cwd: result.site },
  ]);
});

test('--no-build keeps the host, root and directory guards', () => {
  assertRefused(deploy(['--no-build']), /--host/);
  assertRefused(deploy(['--no-build', '--host', 'root@example.test']), /--allow-root/);
  assertRefused(deploy(['--no-build', '--host', 'deploy@example.test', '--dir', '/var/www']));
});

test('without a configured host nothing is built and the ways to set one are named', () => {
  for (const config of [undefined, '', '# no host yet\n']) {
    assertRefused(deploy([], { config }), /--host.*DEPLOY_HOST.*deploy\.env/s);
  }
});

test('the script carries no built-in server', () => {
  const script = readFileSync(join(siteDirectory, 'deploy.sh'), 'utf8');
  assert.doesNotMatch(script, /dominikbreu/);
  assert.doesNotMatch(deploy(['--help']).stdout, /dominikbreu/);
});

test('options override environment variables, which override deploy.env', () => {
  const config = 'DEPLOY_HOST=file@example.test\nDEPLOY_DIR=/srv/file/mqttdiscover\n';
  const env = { DEPLOY_HOST: 'env@example.test', DEPLOY_DIR: '/srv/env/mqttdiscover' };
  assert.equal(destination(deploy([], { config })), 'file@example.test:/srv/file/mqttdiscover/');
  assert.equal(destination(deploy([], { config, env })), 'env@example.test:/srv/env/mqttdiscover/');
  const result = deploy(['--host', 'flag@example.test', '--dir', '/srv/flag/mqttdiscover/'], { config, env });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(destination(result), 'flag@example.test:/srv/flag/mqttdiscover/');
});

test('options also accept the --name=value form', () => {
  const result = deploy(['--host=deploy@example.test', '--dir=/srv/www/mqttdiscover']);
  assert.equal(result.status, 0, result.stderr);
  assert.equal(destination(result), 'deploy@example.test:/srv/www/mqttdiscover/');
});

test('deploy.env allows comments, blank lines and quoted values', () => {
  const config = '# Deployment target\n\nDEPLOY_HOST="deploy@example.test"\nDEPLOY_DIR=\'/srv/www/mqttdiscover\'\n';
  const result = deploy([], { config });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(destination(result), 'deploy@example.test:/srv/www/mqttdiscover/');
});

test('deploy.env is read as settings, never run as shell code', () => {
  for (const config of ['DEPLOY_HOST=deploy@example.test\nDEPLOY_USER=someone\n', 'DEPLOY_HOST=deploy@example.test\ntouch pwned\n', 'export DEPLOY_HOST=deploy@example.test\n']) {
    const result = deploy([], { config });
    assertRefused(result, /deploy\.env/);
    assert.deepEqual(result.siteFiles, ['deploy.env', 'deploy.sh']);
  }
  const result = deploy([], { config: 'DEPLOY_HOST=deploy@example.test$(touch pwned)\n' });
  assert.deepEqual(result.siteFiles, ['deploy.env', 'deploy.sh']);
  assert.equal(destination(result), 'deploy@example.test$(touch pwned):/var/www/mqttdiscover/');
});

test('root is refused unless explicitly allowed', () => {
  assertRefused(deploy(['--host', 'root@example.test']), /--allow-root/);
  assertRefused(deploy([], { config: 'DEPLOY_HOST=root@example.test\n' }), /--allow-root/);
  const result = deploy(['--host', 'root@example.test', '--allow-root']);
  assert.equal(result.status, 0, result.stderr);
  assert.equal(destination(result), 'root@example.test:/var/www/mqttdiscover/');
});

test('dry run passes the non-writing option to rsync while still building and checking', () => {
  const result = deploy(['--dry-run', '--host', 'deploy@example.test']);
  assert.equal(result.status, 0, result.stderr);
  assert.deepEqual(result.calls.map(({ command }) => command), ['npm', 'npm', 'rsync']);
  assert.ok(result.calls.at(-1).args.includes('--dry-run'));
  assert.equal(destination(result), 'deploy@example.test:/var/www/mqttdiscover/');
});

for (const command of ['npm:run:build', 'npm:test']) {
  test(`${command} failure prevents any upload`, () => {
    const result = deploy(['--host', 'deploy@example.test'], { failCommand: command });
    assert.equal(result.status, 17);
    assert.equal(result.calls.some(({ command }) => command === 'rsync'), false);
  });
}

test('an rsync failure is reported as a failed deployment', () => {
  const failCommand = ['rsync', ...rsyncOptions, '--', 'dist/', 'deploy@example.test:/var/www/mqttdiscover/'].join(':');
  const result = deploy(['--host', 'deploy@example.test'], { failCommand });
  assert.equal(result.status, 17);
});

test('deployment rejects a shared directory or traversal before building or syncing', () => {
  for (const directory of ['/', '/var/www/', 'mqttdiscover', '/var/www/../mqttdiscover', '/var/www/./mqttdiscover', '/var/www/mqttdiscover/..']) {
    assertRefused(deploy(['--host', 'deploy@example.test', '--dir', directory]));
    assertRefused(deploy([], { config: `DEPLOY_HOST=deploy@example.test\nDEPLOY_DIR=${directory}\n` }));
  }
});

test('a host that looks like an option is rejected', () => {
  assertRefused(deploy(['--host', '-oProxyCommand=evil']));
});

test('unknown options, positional arguments and missing option values are rejected', () => {
  for (const args of [['--force'], ['deploy@example.test'], ['--host'], ['--host', 'deploy@example.test', '--dir']]) {
    assertRefused(deploy(args), undefined);
  }
});

test('help performs no build or remote command', () => {
  for (const flag of ['--help', '-h']) {
    const result = deploy([flag]);
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /--host/);
    assert.deepEqual(result.calls, []);
  }
});
