'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { withAgent, withoutAgent, merge } = require('../vmargs');

test('adds the agent after the existing arguments', () => {
  assert.strictEqual(
    withAgent('-XX:+UseParallelGC -Xmx2G', '/ext/agent/glassbox-jdt.jar'),
    '-XX:+UseParallelGC -Xmx2G -javaagent:/ext/agent/glassbox-jdt.jar');
  assert.strictEqual(withAgent('', '/a/glassbox-jdt.jar'), '-javaagent:/a/glassbox-jdt.jar');
  assert.strictEqual(withAgent(undefined, '/a/glassbox-jdt.jar'), '-javaagent:/a/glassbox-jdt.jar');
});

test('replaces an older GlassBox agent and keeps other agents', () => {
  assert.strictEqual(
    withAgent(
      '-javaagent:/old/glassbox-jdt-0.0.9.jar -Xmx2G -javaagent:/lombok.jar',
      '/new/glassbox-jdt.jar'),
    '-Xmx2G -javaagent:/lombok.jar -javaagent:/new/glassbox-jdt.jar');
});

test('is idempotent', () => {
  const once = withAgent('-Xmx2G', '/a/glassbox-jdt.jar');
  assert.strictEqual(withAgent(once, '/a/glassbox-jdt.jar'), once);
});

test('quotes paths with spaces and uses forward slashes', () => {
  assert.strictEqual(
    withAgent('-Xmx2G', 'C:\\Users\\Jane Doe\\ext\\glassbox-jdt.jar'),
    '-Xmx2G "-javaagent:C:/Users/Jane Doe/ext/glassbox-jdt.jar"');
  assert.strictEqual(
    withoutAgent('-Xmx2G "-javaagent:C:/Users/Jane Doe/ext/glassbox-jdt.jar"'),
    '-Xmx2G');
});

test('removes only the GlassBox agent', () => {
  assert.strictEqual(
    withoutAgent('-javaagent:/lombok.jar -javaagent:/x/glassbox-jdt.jar -Xmx1G'),
    '-javaagent:/lombok.jar -Xmx1G');
  assert.strictEqual(withoutAgent(''), '');
});

test('appends the arguments of another value in their order, so that they still win', () => {
  assert.strictEqual(
    merge('-Xmx4G -Dp="a b"', '-Xmx2G -Xmx4G -Dp="a b"'),
    '-Xmx4G -Dp="a b" -Xmx2G -Xmx4G -Dp="a b"');
  assert.strictEqual(merge(undefined, '-Xmx2G'), '-Xmx2G');
  assert.strictEqual(merge('-Xmx4G', ''), '-Xmx4G');
});

test('a collector of the other value replaces every collector of the base', () => {
  assert.strictEqual(
    merge('-XX:+UseParallelGC -Xmx2G -XX:+UseSerialGC', '-XX:+UseG1GC -Xmx4G'),
    '-Xmx2G -XX:+UseG1GC -Xmx4G');
  assert.strictEqual(merge('-XX:+UseParallelGC -Xmx2G', '-Xmx4G'), '-XX:+UseParallelGC -Xmx2G -Xmx4G');
  assert.strictEqual(merge('-XX:-UseParallelGC', '-XX:+UseZGC'), '-XX:-UseParallelGC -XX:+UseZGC');
});
