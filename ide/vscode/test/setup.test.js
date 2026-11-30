'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { plan, agentIn, stableAgentPath } = require('../setup');

const AGENT = '/ext/glassbox-0.2.0/agent/glassbox-jdt.jar';

test('asks when no scope has the agent', () => {
  assert.deepStrictEqual(plan({ global: '-Xmx2G', workspace: undefined }, AGENT, false), {
    action: 'ask',
  });
});

test('does not ask again after "Never"', () => {
  assert.deepStrictEqual(plan({ global: '', workspace: '' }, AGENT, true), { action: 'none' });
});

test('does nothing when the agent is there already, in either scope', () => {
  assert.deepStrictEqual(plan({ global: `-javaagent:${AGENT}` }, AGENT, false), { action: 'none' });
  assert.deepStrictEqual(plan({ workspace: `-Xmx1G -javaagent:${AGENT}` }, AGENT, true), {
    action: 'none',
  });
});

test('asks before updating an older GlassBox agent, in the scope it is already in', () => {
  const old = '-Xmx2G -javaagent:/ext/glassbox-0.1.0/agent/glassbox-jdt.jar';
  assert.deepStrictEqual(plan({ global: '-Xmx1G', workspace: old }, AGENT, false), {
    action: 'ask',
    outdated: true,
    scope: 'workspace',
  });
  // "Never" only silences the initial offer, not an update of an agent already configured.
  assert.deepStrictEqual(plan({ global: '-Xmx1G', workspace: old }, AGENT, true), {
    action: 'ask',
    outdated: true,
    scope: 'workspace',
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
