// Test launches of the Test Runner for Java run the language server's own output, where nothing is
// opened. The language server bundle puts the opened classes of the last Gradle or Maven build in
// front of the launch's class path (glassbox.testClasspath), or answers why the launch must not
// start: the copy is missing or older than the code.
'use strict';

const COMMAND = 'glassbox.testClasspath';

/**
 * The launch with the opened classes, or undefined (VS Code then does not start it) after showing
 * the GlassBox message. A launch without project and class path (attach, a remote JVM) and a
 * language server without the command keep the launch as it is.
 */
async function resolve(config, execute, showError) {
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
  if (answer && answer.error) {
    showError(answer.error);
    return undefined;
  }
  return answer && Array.isArray(answer.classPaths)
    ? { ...config, classPaths: answer.classPaths }
    : config;
}

module.exports = { COMMAND, resolve };
