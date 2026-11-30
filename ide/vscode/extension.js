// GlassBox in VS Code: adds the GlassBox JDT agent to the Java language server of the Red Hat Java
// extension, so test code sees opened members without errors, and offers the GlassBox fixes as
// code actions; the language server computes them (server/, contributes.javaExtensions).
'use strict';

const vscode = require('vscode');
const { withAgent, withoutAgent } = require('./vmargs');
const fixes = require('./fixes');
const setup = require('./setup');

const SECTION = 'java.jdt.ls';
const KEY = 'vmargs';
const DECLINED = 'glassbox.agentDeclined';

const ALL_PROJECTS = 'For All Projects';
const THIS_WORKSPACE = 'This Workspace Only';
const NOT_NOW = 'Not Now';
const NEVER = 'Never';

function target(scope) {
  return scope === 'workspace'
    ? vscode.ConfigurationTarget.Workspace
    : vscode.ConfigurationTarget.Global;
}

/** The vmargs of both scopes, as set by the user (undefined if not set there). */
function settings() {
  const inspected = vscode.workspace.getConfiguration(SECTION).inspect(KEY) || {};
  return { global: inspected.globalValue, workspace: inspected.workspaceValue };
}

async function write(scope, vmargs) {
  await vscode.workspace.getConfiguration(SECTION).update(KEY, vmargs, target(scope));
}

async function offerReload(message) {
  const reload = 'Reload Window';
  if ((await vscode.window.showInformationMessage(message, reload)) === reload) {
    await vscode.commands.executeCommand('workbench.action.reloadWindow');
  }
}

/** Asks where to add the agent; adds it there. */
async function enable(agent, context, question) {
  const choices = vscode.workspace.workspaceFolders
    ? [ALL_PROJECTS, THIS_WORKSPACE, NOT_NOW, NEVER]
    : [ALL_PROJECTS, NOT_NOW, NEVER];
  const choice = await vscode.window.showInformationMessage(question, ...choices);
  if (choice === NEVER) {
    await context.globalState.update(DECLINED, true);
    return;
  }
  if (choice !== ALL_PROJECTS && choice !== THIS_WORKSPACE) {
    return;
  }
  const scope = choice === THIS_WORKSPACE ? 'workspace' : 'global';
  await context.globalState.update(DECLINED, false);
  await write(scope, withAgent(settings()[scope] || '', agent));
  await offerReload(
    'GlassBox: the agent was added to the Java language server. Reload the window to use it.');
}

/** Removes the agent from both scopes. */
async function disable() {
  const current = settings();
  let changed = false;
  for (const scope of ['global', 'workspace']) {
    if (current[scope] !== undefined && withoutAgent(current[scope]) !== current[scope]) {
      await write(scope, withoutAgent(current[scope]) || undefined);
      changed = true;
    }
  }
  if (changed) {
    await offerReload('GlassBox: the agent was removed from the Java language server.');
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

async function activate(context) {
  const agent = context.asAbsolutePath('agent/glassbox-jdt.jar');
  context.subscriptions.push(
    vscode.commands.registerCommand('glassbox.enable', () =>
      enable(agent, context, 'GlassBox: where should the agent be added to the Java language server?')),
    vscode.commands.registerCommand('glassbox.disable', disable),
    vscode.languages.registerCodeActionsProvider(
      { language: 'java', scheme: 'file' },
      new GlassBoxCodeActions(),
      { providedCodeActionKinds: [vscode.CodeActionKind.QuickFix, vscode.CodeActionKind.RefactorRewrite] }));
  const decision = setup.plan(settings(), agent, context.globalState.get(DECLINED, false));
  if (decision.action === 'refresh') {
    await write(decision.scope, decision.vmargs);
    await offerReload('GlassBox: the agent of the updated extension is in place. Reload the window.');
  } else if (decision.action === 'ask') {
    await enable(
      agent,
      context,
      'GlassBox: test code sees members opened by @GlassBox and @GlassBoxFor without errors once'
        + ' the GlassBox agent runs in the Java language server. Add it?');
  }
}

function deactivate() {}

module.exports = { activate, deactivate };
