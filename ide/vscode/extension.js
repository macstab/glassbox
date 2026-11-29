// Adds the GlassBox JDT agent to the Java language server of the Red Hat Java extension.
'use strict';

const vscode = require('vscode');
const { withAgent, withoutAgent } = require('./vmargs');

const SECTION = 'java.jdt.ls';
const KEY = 'vmargs';

async function update(next, message) {
  const config = vscode.workspace.getConfiguration(SECTION);
  const current = config.get(KEY) || '';
  if (next(current) === current) {
    return;
  }
  await config.update(KEY, next(current), vscode.ConfigurationTarget.Global);
  const restart = 'Reload Window';
  const choice = await vscode.window.showInformationMessage(message, restart);
  if (choice === restart) {
    await vscode.commands.executeCommand('workbench.action.reloadWindow');
  }
}

function activate(context) {
  const agent = context.asAbsolutePath('agent/glassbox-jdt.jar');
  const enable = () =>
    update(
      (vmargs) => withAgent(vmargs, agent),
      'GlassBox: the agent was added to the Java language server. Reload the window to use it.');
  const disable = () =>
    update(
      withoutAgent,
      'GlassBox: the agent was removed from the Java language server. Reload the window.');
  context.subscriptions.push(
    vscode.commands.registerCommand('glassbox.enable', enable),
    vscode.commands.registerCommand('glassbox.disable', disable));
  return enable();
}

function deactivate() {}

module.exports = { activate, deactivate };
