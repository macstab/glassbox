// Copies the agent and the language server bundle built by Gradle into the extension:
// ./gradlew :glassbox-jdt:shadowJar :glassbox-jdtls:bundle
'use strict';

const fs = require('fs');
const path = require('path');
const { glassBoxVersion, builtArtifacts } = require('./version');

const ide = path.join(__dirname, '..', '..');
const extension = path.join(__dirname, '..');
const version = glassBoxVersion(
  fs.readFileSync(path.join(ide, '..', 'gradle.properties'), 'utf8'), process.env);
const built = builtArtifacts(version);

function copy(source, target, task) {
  if (!fs.existsSync(source)) {
    throw new Error(`No ${source}; run ./gradlew ${task} first`
      + ' (a build with -Pversion: pass the same version in GLASSBOX_VERSION)');
  }
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.copyFileSync(source, target);
  console.log(`GlassBox: bundled ${path.basename(source)}`);
}

copy(
  path.join(ide, 'jdt', 'build', 'libs', built.agent),
  path.join(extension, 'agent', 'glassbox-jdt.jar'),
  ':glassbox-jdt:shadowJar');
copy(
  path.join(ide, 'jdtls', 'build', 'bundle', built.server),
  path.join(extension, 'server', 'com.macstab.glassbox.jdtls.jar'),
  ':glassbox-jdtls:bundle');
