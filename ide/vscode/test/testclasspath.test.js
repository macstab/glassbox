'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { COMMAND, resolve } = require('../testclasspath');

const launch = {
  type: 'java',
  request: 'launch',
  name: 'Launch Java Tests - CalcTest',
  projectName: 'demo',
  classPaths: ['/demo/bin/main', '/demo/bin/test'],
};

function server(answer) {
  const calls = [];
  const execute = async (...args) => {
    calls.push(args);
    if (answer instanceof Error) throw answer;
    return answer;
  };
  return { calls, execute };
}

test('asks the language server for the classpath with the opened classes', async () => {
  const { calls, execute } = server({ classPaths: ['/demo/build/glassbox/classes/main', '/demo/bin/main', '/demo/bin/test'] });

  const resolved = await resolve(launch, execute, () => assert.fail('no message'));

  assert.deepStrictEqual(calls, [
    ['java.execute.workspaceCommand', COMMAND, 'demo', ['/demo/bin/main', '/demo/bin/test']]]);
  assert.deepStrictEqual(resolved.classPaths,
    ['/demo/build/glassbox/classes/main', '/demo/bin/main', '/demo/bin/test']);
  assert.strictEqual(resolved.name, launch.name);
  assert.deepStrictEqual(launch.classPaths, ['/demo/bin/main', '/demo/bin/test'], 'the input stays as it was');
});

test('a missing or stale copy warns and starts the launch without the copy', async () => {
  const shown = [];
  const message = 'GlassBox: the opened classes of /demo are missing.';
  const { execute } = server({ warning: message, classPaths: launch.classPaths });

  const resolved = await resolve(launch, execute, (m) => shown.push(m));

  assert.deepStrictEqual(resolved.classPaths, launch.classPaths);
  assert.deepStrictEqual(shown, [message]);
});

test('a launch without project or classpath is left alone', async () => {
  const { calls, execute } = server({ warning: 'never asked' });
  const attach = { type: 'java', request: 'attach', hostName: 'localhost', port: 5005 };

  assert.strictEqual(await resolve(attach, execute, () => {}), attach);
  assert.strictEqual(await resolve(undefined, execute, () => {}), undefined);
  assert.deepStrictEqual(calls, []);
});

test('a language server without the command does not block the launch', async () => {
  assert.strictEqual(await resolve(launch, server(new Error('unknown command')).execute, () => {}), launch);
  assert.strictEqual(await resolve(launch, server(null).execute, () => {}), launch);
});

test('a modular launch gets its module path patched the same way', async () => {
  const modular = { ...launch, modulePaths: ['/demo/bin/test', '/lib/a.jar'] };
  const { calls, execute } = server({
    classPaths: ['/demo/opened', '/demo/bin/main'],
    modulePaths: ['/demo/opened', '/demo/bin/test', '/lib/a.jar'],
  });

  const resolved = await resolve(modular, execute, () => assert.fail('no message'));

  assert.deepStrictEqual(calls, [
    ['java.execute.workspaceCommand', COMMAND, 'demo', launch.classPaths, modular.modulePaths]]);
  assert.deepStrictEqual(resolved.classPaths, ['/demo/opened', '/demo/bin/main']);
  assert.deepStrictEqual(resolved.modulePaths, ['/demo/opened', '/demo/bin/test', '/lib/a.jar']);
  assert.deepStrictEqual(modular.modulePaths, ['/demo/bin/test', '/lib/a.jar'], 'the input stays as it was');
});

test('an answer without a module path keeps the launch module path', async () => {
  const modular = { ...launch, modulePaths: ['/lib/a.jar'] };

  const resolved = await resolve(modular, server({ classPaths: ['/x'] }).execute, () => {});

  assert.deepStrictEqual(resolved.modulePaths, ['/lib/a.jar']);
});
