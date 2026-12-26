'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { plan, agentIn, stableAgentPath } = require('../setup');

const AGENT = '/home/u/.glassbox/agents/glassbox-jdt-0.2.0.jar';

test('asks when no scope has the agent', () => {
  assert.deepStrictEqual(plan({ global: '-Xmx2G', workspace: undefined }, AGENT, false), {
    action: 'ask',
  });
});

test('does not ask again after "Don\'t Ask Again"', () => {
  assert.deepStrictEqual(plan({ global: '', workspace: '' }, AGENT, true), { action: 'none' });
});

test('does nothing when the agent is in the user settings already', () => {
  assert.deepStrictEqual(plan({ global: `-javaagent:${AGENT}` }, AGENT, false), { action: 'none' });
  assert.deepStrictEqual(plan({ global: `-Xmx1G -javaagent:${AGENT}` }, AGENT, true), {
    action: 'none',
  });
});

test('asks before updating an older GlassBox agent in the user settings', () => {
  const old = '-Xmx2G -javaagent:/home/u/.glassbox/agents/glassbox-jdt-0.1.0.jar';
  assert.deepStrictEqual(plan({ global: old }, AGENT, false), { action: 'ask', outdated: true });
  // "Don't Ask Again" only silences the initial offer, not an update of an agent already configured.
  assert.deepStrictEqual(plan({ global: old }, AGENT, true), { action: 'ask', outdated: true });
  // Numeric, not textual: 0.10.0 is newer than 0.9.0.
  assert.deepStrictEqual(plan({ global: '-javaagent:/a/glassbox-jdt-0.9.0.jar' }, '/b/glassbox-jdt-0.10.0.jar', false), {
    action: 'ask',
    outdated: true,
  });
});

test('leaves a hand-configured agent of the same version alone', () => {
  const same = '-javaagent:/opt/tools/glassbox-jdt-0.2.0.jar';
  assert.deepStrictEqual(plan({ global: same }, AGENT, false), { action: 'none' });
});

test('leaves a newer agent alone instead of downgrading it', () => {
  const newer = '-javaagent:/opt/tools/glassbox-jdt-0.3.0.jar';
  assert.deepStrictEqual(plan({ global: newer }, AGENT, false), { action: 'none' });
});

test('treats an agent whose version cannot be read as user-managed', () => {
  const unnamed = '-javaagent:/opt/tools/glassbox-jdt.jar';
  assert.deepStrictEqual(plan({ global: unnamed }, AGENT, false), { action: 'none' });
});

test('offers to move an agent from the workspace settings, whatever its path', () => {
  const old = '-Xmx2G -javaagent:/ext/glassbox-jdt-0.1.0.jar';
  assert.deepStrictEqual(plan({ global: '-Xmx1G', workspace: old }, AGENT, true), {
    action: 'ask',
    move: true,
  });
  assert.deepStrictEqual(plan({ workspace: `-javaagent:${AGENT}` }, AGENT, false), {
    action: 'ask',
    move: true,
  });
});

test('offers to move a workspace value that replaces the user value with the agent', () => {
  const user = `-Xmx4G -javaagent:${AGENT}`;
  assert.deepStrictEqual(plan({ global: user, workspace: '-Xmx2G' }, AGENT, false), {
    action: 'ask',
    override: true,
  });
  assert.deepStrictEqual(plan({ global: user, workspaceFolder: '-Xmx2G' }, AGENT, true), {
    action: 'ask',
    override: true,
  });
  // The narrowest scope wins: a folder value with the agent is not an override.
  assert.deepStrictEqual(plan({ global: user, workspace: '-Xmx2G', workspaceFolder: user }, AGENT, false), {
    action: 'ask',
    move: true,
  });
  assert.deepStrictEqual(plan({ global: user, workspace: '-Xmx2G' }, AGENT, false, true), {
    action: 'none',
  });
});

test('finds quoted agent paths', () => {
  assert.strictEqual(
    agentIn('-Xmx2G "-javaagent:C:/Users/Jane Doe/glassbox-jdt.jar"'),
    'C:/Users/Jane Doe/glassbox-jdt.jar',
  );
});

test('copies the agent jar to a stable location under the home directory', () => {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'glassbox-home-'));
  const bundled = path.join(home, 'bundled.jar');
  fs.writeFileSync(bundled, 'agent bytes');

  const target = stableAgentPath(bundled, 'glassbox-jdt-1.2.3.jar', home);

  assert.strictEqual(target, path.join(home, '.glassbox', 'agents', 'glassbox-jdt-1.2.3.jar'));
  assert.strictEqual(fs.readFileSync(target, 'utf8'), 'agent bytes');
  fs.rmSync(home, { recursive: true, force: true });
});

test('reuses an identical copy already at the stable location', () => {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'glassbox-home-'));
  const bundled = path.join(home, 'bundled.jar');
  fs.writeFileSync(bundled, 'agent bytes');
  const first = stableAgentPath(bundled, 'glassbox-jdt-1.2.3.jar', home);
  const before = fs.statSync(first).mtimeMs;

  const second = stableAgentPath(bundled, 'glassbox-jdt-1.2.3.jar', home);

  assert.strictEqual(second, first);
  assert.strictEqual(fs.statSync(second).mtimeMs, before);
  fs.rmSync(home, { recursive: true, force: true });
});
