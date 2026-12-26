'use strict';

const test = require('node:test');
const assert = require('node:assert');
const { glassBoxVersion, builtArtifacts } = require('../scripts/version');

const PROPERTIES = 'group=com.macstab.glassbox\nversion=1.1.0\n';

test('the version comes from gradle.properties', () => {
  assert.strictEqual(glassBoxVersion(PROPERTIES, {}), '1.1.0');
});

test('the build passes its own version (-Pversion) in GLASSBOX_VERSION', () => {
  assert.strictEqual(glassBoxVersion(PROPERTIES, { GLASSBOX_VERSION: '2.0.0-LOCAL' }), '2.0.0-LOCAL');
});

test('gradle.properties without a version is refused', () => {
  assert.throws(() => glassBoxVersion('group=com.macstab.glassbox\n', {}), /No version/);
});

test('the agent and the server bundle are the ones of exactly this version', () => {
  assert.deepStrictEqual(builtArtifacts('2.0.0-LOCAL'), {
    agent: 'glassbox-jdt-2.0.0-LOCAL.jar',
    server: 'com.macstab.glassbox.jdtls-2.0.0-LOCAL.jar',
  });
});
