'use strict';

// The build scripts, run in this process with the file system and vsce stood in for.
const test = require('node:test');
const assert = require('node:assert');
const childProcess = require('child_process');
const fs = require('fs');
const path = require('path');

const extension = path.join(__dirname, '..');
const ide = path.join(extension, '..');
const repoRoot = path.join(ide, '..');

/** Runs a script of scripts/ with the given environment variables set, restored afterwards. */
function run(script, env) {
  const saved = Object.fromEntries(Object.keys(env).map((key) => [key, process.env[key]]));
  Object.entries(env).forEach(([key, value]) => {
    if (value === undefined) delete process.env[key];
    else process.env[key] = value;
  });
  const file = require.resolve(`../scripts/${script}`);
  delete require.cache[file];
  try {
    require(file);
  } finally {
    Object.entries(saved).forEach(([key, value]) => {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    });
  }
}

/** Stands in for the copies; {@code existing} are the build outputs that exist. */
function fakeFiles(t, existing) {
  const exists = fs.existsSync;
  const copies = [];
  const directories = [];
  t.mock.method(fs, 'existsSync', (p) => (existing.includes(p) ? true : exists(p)));
  t.mock.method(fs, 'mkdirSync', (p, options) => directories.push([p, options]));
  t.mock.method(fs, 'copyFileSync', (source, target) => copies.push([source, target]));
  return { copies, directories };
}

const AGENT = path.join(ide, 'jdt', 'build', 'libs', 'glassbox-jdt-9.8.7-TEST.jar');
const SERVER = path.join(ide, 'jdtls', 'build', 'bundle', 'com.macstab.glassbox.jdtls-9.8.7-TEST.jar');

test('copy-agent bundles the agent and the language server of exactly the version built', (t) => {
  const { copies, directories } = fakeFiles(t, [AGENT, SERVER]);
  const log = t.mock.method(console, 'log', () => {});

  run('copy-agent.js', { GLASSBOX_VERSION: '9.8.7-TEST' });

  assert.deepStrictEqual(copies, [
    [AGENT, path.join(extension, 'agent', 'glassbox-jdt.jar')],
    [SERVER, path.join(extension, 'server', 'com.macstab.glassbox.jdtls.jar')],
  ]);
  assert.deepStrictEqual(directories, [
    [path.join(extension, 'agent'), { recursive: true }],
    [path.join(extension, 'server'), { recursive: true }],
  ]);
  assert.deepStrictEqual(log.mock.calls.map((c) => c.arguments[0]), [
    'GlassBox: bundled glassbox-jdt-9.8.7-TEST.jar',
    'GlassBox: bundled com.macstab.glassbox.jdtls-9.8.7-TEST.jar',
  ]);
});

test('copy-agent refuses a missing build of the version and names the task that makes it', (t) => {
  const { copies } = fakeFiles(t, [SERVER]);

  assert.throws(
    () => run('copy-agent.js', { GLASSBOX_VERSION: '9.8.7-TEST' }),
    (e) => e.message === `No ${AGENT}; run ./gradlew :glassbox-jdt:shadowJar first`
      + ' (a build with -Pversion: pass the same version in GLASSBOX_VERSION)');
  assert.deepStrictEqual(copies, []);
});

function fakePackaging(t) {
  const { copies } = fakeFiles(t, []);
  const vsce = t.mock.method(childProcess, 'execFileSync', () => {});
  return { copies, vsce };
}

test('package copies the notices and lets vsce point the README at GitHub for a release', (t) => {
  const { copies, vsce } = fakePackaging(t);

  run('package.js', { GLASSBOX_VERSION: '9.8.7-TEST', GLASSBOX_LOCAL: undefined });

  assert.deepStrictEqual(copies, [
    [path.join(repoRoot, 'NOTICE'), path.join(extension, 'NOTICE')],
    [path.join(repoRoot, 'THIRD-PARTY-NOTICES'), path.join(extension, 'THIRD-PARTY-NOTICES')],
  ]);
  assert.strictEqual(vsce.mock.callCount(), 1);
  const [command, args, options] = vsce.mock.calls[0].arguments;
  assert.strictEqual(command, 'npx');
  assert.deepStrictEqual(args, ['--yes', '@vscode/vsce@4.1.1', 'package', '9.8.7-TEST',
    '--no-git-tag-version', '--no-update-package-json', '--no-dependencies',
    '--out', 'glassbox-9.8.7-TEST.vsix',
    '--baseImagesUrl', 'https://github.com/macstab/glassbox/raw/HEAD/ide/vscode',
    '--baseContentUrl', 'https://github.com/macstab/glassbox/blob/HEAD/ide/vscode']);
  assert.deepStrictEqual(options, { cwd: extension, stdio: 'inherit' });
});

test('package keeps the README images relative for a local build', (t) => {
  const { vsce } = fakePackaging(t);

  run('package.js', { GLASSBOX_VERSION: '9.8.7-TEST', GLASSBOX_LOCAL: '1' });

  const [, args] = vsce.mock.calls[0].arguments;
  assert.deepStrictEqual(args.slice(3), ['9.8.7-TEST',
    '--no-git-tag-version', '--no-update-package-json', '--no-dependencies',
    '--out', 'glassbox-9.8.7-TEST.vsix', '--no-rewrite-relative-links']);
});
