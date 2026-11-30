'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { plan, agentIn } = require('../setup');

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

test('moves the agent of an older extension version in the scope the user chose', () => {
  const old = '-Xmx2G -javaagent:/ext/glassbox-0.1.0/agent/glassbox-jdt.jar';
  assert.deepStrictEqual(plan({ global: '-Xmx1G', workspace: old }, AGENT, false), {
    action: 'refresh',
    scope: 'workspace',
    vmargs: `-Xmx2G -javaagent:${AGENT}`,
  });
});

test('finds quoted agent paths', () => {
  assert.strictEqual(
    agentIn('-Xmx2G "-javaagent:C:/Users/Jane Doe/glassbox-jdt.jar"'),
    'C:/Users/Jane Doe/glassbox-jdt.jar',
  );
});
