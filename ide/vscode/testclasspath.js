// Test launches of the Test Runner for Java run the language server's own output, where nothing is
// opened. The language server bundle puts the opened classes of the last Gradle or Maven build in
// front of the launch's class path (glassbox.testClasspath); on a copy missing or older than the
// code the launch still starts, on the class path as computed, and a GlassBox warning explains that
// a test using an opened member will fail.
'use strict';

const COMMAND = 'glassbox.testClasspath';

/**
 * The launch with the opened classes, after showing the GlassBox message if the copy is missing or
 * stale; the launch never stays blocked. A launch without project and class path (attach, a remote
 * JVM) and a language server without the command keep the launch as it is.
 */
async function resolve(config, execute, showWarning) {
  if (!config || !config.projectName || !Array.isArray(config.classPaths)) {
    return config;
  }
  let answer;
  try {
    answer = await execute(
      'java.execute.workspaceCommand', COMMAND, config.projectName, config.classPaths);
  } catch (e) {
    return config;
  }
  if (answer && answer.warning) {
    showWarning(answer.warning);
  }
  return answer && Array.isArray(answer.classPaths)
    ? { ...config, classPaths: answer.classPaths }
    : config;
}

module.exports = { COMMAND, resolve };
