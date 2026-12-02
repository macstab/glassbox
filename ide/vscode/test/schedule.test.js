'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { debounce, cancel, retry } = require('../schedule');

test('runs the call once the delay passes', async () => {
  const timers = new Map();
  let calls = 0;
  debounce(timers, 'a', 10, () => calls++);
  assert.strictEqual(calls, 0);
  await new Promise((r) => setTimeout(r, 30));
  assert.strictEqual(calls, 1);
  assert.strictEqual(timers.size, 0);
});

test('a later call for the same key replaces the pending one', async () => {
  const timers = new Map();
  const calls = [];
  debounce(timers, 'a', 10, () => calls.push('first'));
  debounce(timers, 'a', 10, () => calls.push('second'));
  await new Promise((r) => setTimeout(r, 30));
  assert.deepStrictEqual(calls, ['second']);
});

test('cancel drops the pending call and clears the entry', async () => {
  const timers = new Map();
  let calls = 0;
  debounce(timers, 'a', 10, () => calls++);
  cancel(timers, 'a');
  assert.strictEqual(timers.size, 0);
  await new Promise((r) => setTimeout(r, 30));
  assert.strictEqual(calls, 0);
});

test('cancel does nothing for a key without a pending call', () => {
  const timers = new Map();
  assert.doesNotThrow(() => cancel(timers, 'missing'));
});

test('retry returns the result once the action succeeds', async () => {
  let attempts = 0;
  const result = await retry(() => {
    attempts++;
    if (attempts < 3) throw new Error('not ready yet');
    return 'ok';
  }, 5, 5);
  assert.strictEqual(result, 'ok');
  assert.strictEqual(attempts, 3);
});

test('retry gives up after the bound and throws the last error', async () => {
  let attempts = 0;
  await assert.rejects(
    () =>
      retry(() => {
        attempts++;
        throw new Error('never ready');
      }, 3, 5),
    /never ready/,
  );
  assert.strictEqual(attempts, 3);
});
