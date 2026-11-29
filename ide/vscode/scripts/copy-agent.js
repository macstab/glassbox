// Copies the agent built by `./gradlew :glassbox-jdt:shadowJar` into the extension.
'use strict';

const fs = require('fs');
const path = require('path');

const libs = path.join(__dirname, '..', '..', 'jdt', 'build', 'libs');
const jar = fs
  .readdirSync(libs)
  .find((name) => /^glassbox-jdt-[^-]+(-SNAPSHOT)?\.jar$/.test(name));
if (!jar) {
  throw new Error(`No agent in ${libs}; run ./gradlew :glassbox-jdt:shadowJar first`);
}
fs.mkdirSync(path.join(__dirname, '..', 'agent'), { recursive: true });
fs.copyFileSync(path.join(libs, jar), path.join(__dirname, '..', 'agent', 'glassbox-jdt.jar'));
console.log(`GlassBox: bundled ${jar}`);
