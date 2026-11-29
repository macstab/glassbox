// Copies the agent and the language server bundle built by Gradle into the extension:
// ./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle
'use strict';

const fs = require('fs');
const path = require('path');

const ide = path.join(__dirname, '..', '..');
const extension = path.join(__dirname, '..');

function copy(directory, pattern, target, task) {
  const name = fs.existsSync(directory) && fs.readdirSync(directory).find((n) => pattern.test(n));
  if (!name) {
    throw new Error(`Nothing in ${directory}; run ./gradlew ${task} first`);
  }
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.copyFileSync(path.join(directory, name), target);
  console.log(`GlassBox: bundled ${name}`);
}

copy(
  path.join(ide, 'jdt', 'build', 'libs'),
  /^glassbox-jdt-[^-]+(-SNAPSHOT)?\.jar$/,
  path.join(extension, 'agent', 'glassbox-jdt.jar'),
  ':glassbox-jdt:shadowJar');
copy(
  path.join(ide, 'jdtls', 'build', 'bundle'),
  /^com\.macstab\.glassbox\.jdtls-.*\.jar$/,
  path.join(extension, 'server', 'com.macstab.glassbox.jdtls.jar'),
  ':glassbox-jdtls:bundle');
