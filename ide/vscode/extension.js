// GlassBox in VS Code: adds the GlassBox JDT agent to the Java language server of the Red Hat Java
// extension, so test code sees opened members without errors, and offers the GlassBox fixes as
// code actions; the language server computes them (server/, contributes.javaExtensions).
'use strict';

const vscode = require('vscode');
const { withAgent, withoutAgent } = require('./vmargs');
const fixes = require('./fixes');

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

class GlassBoxCodeActions {
  async provideCodeActions(document, range, context) {
    const requests = fixes.requests(
      context.diagnostics.map((d) => ({
        code: d.code,
        start: document.offsetAt(d.range.start),
        end: document.offsetAt(d.range.end),
      })),
      document.offsetAt(range.start),
      document.getText());
    const actions = [];
    for (const request of requests) {
      let answer;
      try {
        answer = await vscode.commands.executeCommand(
          'java.execute.workspaceCommand',
          fixes.COMMAND,
          ...fixes.commandArguments(document.uri.toString(), request));
      } catch (e) {
        // The language server is not ready, or an older one without the GlassBox bundle.
        continue;
      }
      for (const fix of answer || []) {
        actions.push(toAction(fix, request.kind, context.diagnostics));
      }
    }
    return actions;
  }
}

function toAction(fix, kind, diagnostics) {
  const action = new vscode.CodeAction(
    fix.title,
    kind === 'access' ? vscode.CodeActionKind.QuickFix : vscode.CodeActionKind.RefactorRewrite);
  const edit = new vscode.WorkspaceEdit();
  for (const change of fix.changes) {
    const { start, end } = change.range;
    edit.replace(
      vscode.Uri.parse(change.uri),
      new vscode.Range(start.line, start.character, end.line, end.character),
      change.newText);
  }
  action.edit = edit;
  if (kind === 'access') {
    action.diagnostics = [...diagnostics];
    action.isPreferred = true;
  }
  return action;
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
    vscode.commands.registerCommand('glassbox.disable', disable),
    vscode.languages.registerCodeActionsProvider(
      { language: 'java', scheme: 'file' },
      new GlassBoxCodeActions(),
      { providedCodeActionKinds: [vscode.CodeActionKind.QuickFix, vscode.CodeActionKind.RefactorRewrite] }));
  return enable();
}

function deactivate() {}

module.exports = { activate, deactivate };
