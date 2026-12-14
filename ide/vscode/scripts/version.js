// The one version of GlassBox the extension is packaged with, and the artifacts of that version.
'use strict';

/**
 * The version Gradle builds with: GLASSBOX_VERSION when the build passes its own (runVsCode, also
 * with -Pversion), else the one in the root gradle.properties.
 *
 * @param properties the text of gradle.properties
 * @param env the environment
 */
function glassBoxVersion(properties, env) {
  if (env.GLASSBOX_VERSION) {
    return env.GLASSBOX_VERSION;
  }
  const match = properties.match(/^version\s*=\s*(\S+)\s*$/m);
  if (!match) {
    throw new Error('No version in gradle.properties');
  }
  return match[1];
}

/**
 * The file names of the agent (:glassbox-jdt:shadowJar) and the language server bundle
 * (:glassbox-jdtls:bundle) of this version, so an older build lying next to them is never bundled.
 */
function builtArtifacts(version) {
  return {
    agent: `glassbox-jdt-${version}.jar`,
    server: `com.macstab.glassbox.jdtls-${version}.jar`,
  };
}

module.exports = { glassBoxVersion, builtArtifacts };
