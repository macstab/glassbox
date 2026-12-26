// GlassBox in VS Code: adds the GlassBox JDT agent to the Java language server of the Red Hat Java
// extension, so test code sees opened members without errors, and offers the GlassBox fixes as
// code actions; the language server computes them (server/, contributes.javaExtensions).
'use strict';

const os = require('os');
const vscode = require('vscode');
const { version } = require('./package.json');
const { withAgent, withoutAgent, merge } = require('./vmargs');
const fixes = require('./fixes');
const setup = require('./setup');
const { debounce, cancel, retry } = require('./schedule');
const testClasspath = require('./testclasspath');

const SECTION = 'java.jdt.ls';
const KEY = 'vmargs';
const DECLINED = 'glassbox.agentDeclined';
const OVERRIDE_DECLINED = 'glassbox.overrideDeclined';

const ADD = 'Add';
const MOVE = 'Move';
const NOT_NOW = 'Not Now';
const NEVER = 'Don\'t Ask Again';

function target(scope) {
  return scope === 'workspace'
    ? vscode.ConfigurationTarget.Workspace
    : scope === 'workspaceFolder'
    ? vscode.ConfigurationTarget.WorkspaceFolder
    : vscode.ConfigurationTarget.Global;
}

/**
 * The vmargs of both scopes, as set by the user (undefined if not set there), and the default of
 * the Java extension.
 */
function settings() {
  const inspected = vscode.workspace.getConfiguration(SECTION).inspect(KEY) || {};
  return {
    global: inspected.globalValue,
    workspace: inspected.workspaceValue,
    workspaceFolder: inspected.workspaceFolderValue,
    default: inspected.defaultValue,
  };
}

/** The vmargs in effect in the user settings: what the agent is added to, so nothing is lost. */
function effective() {
  const current = settings();
  return (current.global !== undefined ? current.global : current.default) || '';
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

// What the first offer and the enable command ask; the buttons answer it.
const ADD_QUESTION =
  'GlassBox: add the agent to the Java language server, so test code sees opened members'
  + ' without errors?';

/** Asks whether to add the agent; adds it to the user settings, which apply to every project. */
async function enable(agent, context, question) {
  const choice = await vscode.window.showInformationMessage(question, ADD, NOT_NOW, NEVER);
  if (choice === NEVER) {
    await context.globalState.update(DECLINED, true);
    return;
  }
  if (choice !== ADD) {
    return;
  }
  await context.globalState.update(DECLINED, false);
  await write('global', withAgent(effective(), agent));
  await offerReloadOrOverride(
    agent, context,
    'GlassBox: the agent was added to the Java language server. Reload the window to use it.');
}

/** Asks whether to update an already configured, older GlassBox agent in the user settings. */
async function updateAgent(agent, context) {
  const update = 'Update';
  const choice = await vscode.window.showInformationMessage(
    'GlassBox: the Java language server still points to an older GlassBox agent. Update it to'
      + ' the one of the current extension?',
    update, NOT_NOW);
  if (choice !== update) {
    return;
  }
  await write('global', withAgent(effective(), agent));
  await offerReloadOrOverride(
    agent, context,
    'GlassBox: the agent of the updated extension is in place. Reload the window to use it.');
}

const WORKSPACE_SCOPES = ['workspace', 'workspaceFolder'];

/**
 * Puts the arguments of the workspace scopes, which replace the user value, into the user value
 * together with the agent, and removes them from the workspace: the workspace arguments follow the
 * user value in their order, so they win as before, a workspace collector replaces the user one, and
 * the effective value has the agent.
 */
async function moveToUser(agent) {
  const current = settings();
  let merged = effective();
  for (const scope of WORKSPACE_SCOPES) {
    merged = merge(merged, withoutAgent(current[scope]));
  }
  await write('global', withAgent(merged, agent));
  for (const scope of WORKSPACE_SCOPES) {
    if (current[scope] !== undefined) {
      await write(scope, undefined);
    }
  }
}

/**
 * Asks whether to move the agent from the workspace settings, where older versions added it, to the
 * user settings: the other arguments of the workspace move with it.
 */
async function moveAgent(agent) {
  const choice = await vscode.window.showInformationMessage(
    'GlassBox: the agent is configured in this workspace\'s settings, with a path that exists on one machine only.'
      + ' Move it to your user settings?',
    MOVE, NOT_NOW);
  if (choice !== MOVE) {
    return;
  }
  await moveToUser(agent);
  await offerReload(
    'GlassBox: the agent is in your user settings now. Reload the window to use it.');
}

const NOT_ACTIVE =
  'GlassBox is not active in this workspace: its java.jdt.ls.vmargs replaces your user settings,'
  + ' which hold the agent. Move the workspace arguments into your user settings to use GlassBox here.';

/**
 * A workspace value of the vmargs replaces the user value, and so the agent: asks whether to move
 * its arguments into the user settings. Declining says that GlassBox is not active here.
 */
async function offerOverride(agent, context) {
  const choice = await vscode.window.showInformationMessage(
    'GlassBox: this workspace sets java.jdt.ls.vmargs, which replaces your user settings, so the'
      + ' GlassBox agent is not used here. Move the workspace arguments into your user settings?',
    MOVE, NOT_NOW, NEVER);
  if (choice === MOVE) {
    await moveToUser(agent);
    await offerReload(
      'GlassBox: the agent is in your user settings now. Reload the window to use it.');
    return;
  }
  if (choice === NEVER) {
    await context.workspaceState.update(OVERRIDE_DECLINED, true);
  }
  vscode.window.showWarningMessage(NOT_ACTIVE);
}

/** After the agent was put into the user value: reload, unless a workspace value replaces it. */
async function offerReloadOrOverride(agent, context, message) {
  if (!setup.overrides(settings(), agent)) {
    await offerReload(message);
  } else if (context.workspaceState.get(OVERRIDE_DECLINED, false)) {
    vscode.window.showWarningMessage(NOT_ACTIVE);
  } else {
    await offerOverride(agent, context);
  }
}

/** Removes the agent from both scopes. */
async function disable() {
  const current = settings();
  let changed = false;
  for (const scope of ['global', 'workspace']) {
    if (current[scope] !== undefined && withoutAgent(current[scope]) !== current[scope]) {
      const rest = withoutAgent(current[scope]);
      // Adding the agent copied the Java extension's default arguments into the user value; what
      // is left of them is the default again, which needs no value of its own.
      const isDefault = scope === 'global' && rest === withoutAgent(current.default);
      await write(scope, rest && !isDefault ? rest : undefined);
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
        message: d.message,
        start: document.offsetAt(d.range.start),
        end: document.offsetAt(d.range.end),
      })),
      document.offsetAt(range.start),
      document.getText());
    const actions = [];
    for (const request of requests) {
      for (const fix of await ask(document.uri.toString(), request)) {
        actions.push(toAction(fix, request.kind, context.diagnostics));
      }
    }
    // Offered from the text alone; the edit is computed when the action is chosen (resolved).
    const audit = fixes.auditRequest(document.getText(), document.offsetAt(range.start));
    if (audit) {
      const action = new vscode.CodeAction(fixes.AUDIT_TITLE, vscode.CodeActionKind.RefactorRewrite);
      action.glassBox = { uri: document.uri.toString(), request: audit };
      actions.push(action);
    }
    return actions;
  }

  async resolveCodeAction(action) {
    if (action.glassBox) {
      const [fix] = await ask(action.glassBox.uri, action.glassBox.request);
      if (fix) {
        action.edit = toAction(fix, action.glassBox.request.kind, []).edit;
      }
    }
    return action;
  }
}

/** The fixes the language server offers for a request: none if it is not ready or too old. */
async function ask(uri, request) {
  try {
    return (await vscode.commands.executeCommand(
      'java.execute.workspaceCommand',
      fixes.COMMAND,
      ...fixes.commandArguments(uri, request))) || [];
  } catch (e) {
    // The language server is not ready, or an older one without the GlassBox bundle.
    return [];
  }
}

/**
 * GlassBox's declaration problems as diagnostics of the document, like the build reports them:
 * computed by the language server (glassbox.declarations) when a Java document opens or changes.
 */
function watchDeclarations(context) {
  const collection = vscode.languages.createDiagnosticCollection('glassbox');
  const timers = new Map();
  const sequences = new Map();
  const refresh = async (document) => {
    if (document.languageId !== 'java' || document.uri.scheme !== 'file') {
      return;
    }
    const key = document.uri.toString();
    // A sequence number per document: a response to an older request cannot overwrite a newer one,
    // nor bring back what a later refresh cleared.
    const sequence = (sequences.get(key) || 0) + 1;
    sequences.set(key, sequence);
    if (!document.getText().includes('GlassBox')) {
      collection.delete(document.uri);
      return;
    }
    let problems;
    try {
      // Bounded retries with a short backoff: at startup the server answers only once it is ready.
      problems = await retry(
        () => vscode.commands.executeCommand(
          'java.execute.workspaceCommand', fixes.DECLARATIONS, document.uri.toString()),
        3, 1000);
    } catch (e) {
      return; // the language server never became ready
    }
    if (document.isClosed || sequences.get(key) !== sequence) {
      return; // closed, or superseded by a later refresh of the same document
    }
    collection.set(document.uri, (problems || []).map((problem) => {
      const { start, end } = problem.range;
      const diagnostic = new vscode.Diagnostic(
        new vscode.Range(start.line, start.character, end.line, end.character),
        problem.message,
        problem.severity === 1
          ? vscode.DiagnosticSeverity.Error
          : problem.severity === 2
            ? vscode.DiagnosticSeverity.Warning
            : vscode.DiagnosticSeverity.Information);
      diagnostic.source = 'GlassBox';
      return diagnostic;
    }));
  };
  // While typing: at most one request per document every half second.
  const later = (document) => debounce(timers, document.uri.toString(), 500, () => refresh(document));
  const close = (document) => {
    const key = document.uri.toString();
    cancel(timers, key);
    sequences.delete(key);
    collection.delete(document.uri);
  };
  context.subscriptions.push(
    collection,
    vscode.workspace.onDidOpenTextDocument(refresh),
    vscode.workspace.onDidSaveTextDocument(refresh),
    vscode.workspace.onDidChangeTextDocument((event) => later(event.document)),
    vscode.workspace.onDidCloseTextDocument(close),
    { dispose: () => timers.forEach((_, key) => cancel(timers, key)) });
  // Documents open at startup: once the Java language server is ready (it can take a while).
  javaServerReady().then(() => vscode.workspace.textDocuments.forEach(refresh));
}

/** Resolves when the Java language server is ready, or at once without the Java extension's API. */
async function javaServerReady() {
  try {
    const java = vscode.extensions && vscode.extensions.getExtension('redhat.java');
    const api = java ? await java.activate() : undefined;
    if (api && typeof api.serverReady === 'function') {
      await api.serverReady();
    }
  } catch (e) {
    // no API to wait on: the bounded retries of refresh cover the start
  }
}

/**
 * Like IntelliJ's gutter icon: a lens over every member @GlassBox opens, with its uses in tests;
 * a click shows them.
 */
class GlassBoxCodeLenses {
  async provideCodeLenses(document) {
    if (!document.getText().includes('GlassBox')) {
      return [];
    }
    // No path check here: the server already decides test code from the build's policy
    // (glassbox.opened returns nothing for a test unit), so a client-side guess could disagree
    // with it; the content check above already saves the request for the common case.
    let opened;
    try {
      opened = await vscode.commands.executeCommand(
        'java.execute.workspaceCommand', fixes.OPENED, document.uri.toString());
    } catch (e) {
      return [];
    }
    return (opened || []).map((entry) => {
      const { start, end } = entry.range;
      const lens = new vscode.CodeLens(
        new vscode.Range(start.line, start.character, end.line, end.character));
      lens.message = entry.message;
      lens.uri = document.uri;
      return lens;
    });
  }

  async resolveCodeLens(lens, token) {
    if (token && token.isCancellationRequested) {
      return undefined;
    }
    let found;
    try {
      // The server lists the uses in tests itself: the language server's own reference search
      // drops uses it cannot prove visible, which opened members are without the build.
      found = await vscode.commands.executeCommand(
        'java.execute.workspaceCommand', fixes.USES, lens.uri.toString(),
        { line: lens.range.start.line, character: lens.range.start.character });
    } catch (e) {
      found = [];
    }
    if (token && token.isCancellationRequested) {
      return undefined;
    }
    const uses = (found || []).map((use) => new vscode.Location(
      vscode.Uri.parse(use.uri),
      new vscode.Range(
        use.range.start.line, use.range.start.character,
        use.range.end.line, use.range.end.character)));
    lens.command = {
      title: fixes.lensTitle(lens.message, uses.length),
      command: 'editor.action.showReferences',
      arguments: [lens.uri, lens.range.start, uses],
    };
    return lens;
  }
}

/**
 * Members after {@code value.} that the test cannot access yet and GlassBox can open, below the
 * accessible ones; choosing one inserts it and opens it like the quick fix on the access error.
 */
class GlassBoxCompletions {
  async provideCompletionItems(document, position) {
    const text = document.getText();
    const offset = document.offsetAt(position);
    const dot = fixes.dotBefore(text, offset);
    if (dot < 0) return [];
    let members;
    try {
      members = await vscode.commands.executeCommand(
        'java.execute.workspaceCommand', fixes.COMPLETIONS, document.uri.toString(), dot);
    } catch (e) {
      // The language server is not ready, or an older one without the GlassBox bundle.
      return [];
    }
    const range = new vscode.Range(document.positionAt(dot + 1), position);
    return (members || []).map((member) => {
      const shown = fixes.completion(member);
      const item = new vscode.CompletionItem(
        { label: shown.label, detail: shown.detail, description: shown.description },
        member.method ? vscode.CompletionItemKind.Method : vscode.CompletionItemKind.Field);
      item.insertText = member.method ? new vscode.SnippetString(shown.insertText) : shown.insertText;
      item.range = range;
      item.filterText = member.name;
      // Below the members the test can use already.
      item.sortText = `~${member.name}`;
      item.command = {
        title: 'GlassBox: open',
        command: OPEN_CHOSEN,
        arguments: [document.uri.toString(), dot + 1],
      };
      return item;
    });
  }
}

/**
 * Inside the arguments of @GlassBox, @GlassBoxFor and @GlassBoxAudit: the conflicts for accept, the
 * risks of an audit and the versions for until, from the language server, which knows the project's
 * version from the build.
 */
class GlassBoxAnnotationCompletions {
  async provideCompletionItems(document, position) {
    const offset = document.offsetAt(position);
    if (!fixes.inGlassBoxArguments(document.getText(), offset)) return [];
    let answer;
    try {
      answer = await vscode.commands.executeCommand(
        'java.execute.workspaceCommand', fixes.ANNOTATION_COMPLETIONS, document.uri.toString(), offset);
    } catch (e) {
      return [];
    }
    if (!answer || !answer.start) return [];
    const range = new vscode.Range(
      answer.start.line, answer.start.character, position.line, position.character);
    return (answer.items || []).map((entry, index) => {
      const item = new vscode.CompletionItem(entry.label, vscode.CompletionItemKind.EnumMember);
      item.insertText = entry.text;
      if (entry.shortText && entry.importEdit) {
        // The short name, with the import it needs added where imports go.
        const { start, newText } = entry.importEdit;
        item.insertText = entry.shortText;
        item.additionalTextEdits = [
          vscode.TextEdit.insert(new vscode.Position(start.line, start.character), newText),
        ];
      }
      item.range = range;
      item.detail = 'GlassBox';
      // Above the language server's own guesses, in the order the server lists them.
      item.sortText = `!${String(index).padStart(2, '0')}`;
      return item;
    });
  }
}

const OPEN_CHOSEN = 'glassbox.openChosen';
const FIND_REFLECTION_USAGES = 'glassbox.findReflectionUsages';

/** Opens the member just inserted at {@code start}: the first fix of its access error. */
async function openChosen(uri, start) {
  const document = await vscode.workspace.openTextDocument(vscode.Uri.parse(uri));
  const end = start + /^[\p{L}\p{N}_$]*/u.exec(document.getText().slice(start))[0].length;
  let answer;
  try {
    answer = await vscode.commands.executeCommand(
      'java.execute.workspaceCommand',
      fixes.COMMAND,
      ...fixes.commandArguments(uri, { kind: 'access', start, length: end - start }));
  } catch (e) {
    return;
  }
  if (answer && answer.length > 0) {
    await vscode.workspace.applyEdit(toAction(answer[0], 'access', []).edit);
  }
}

/**
 * GlassBox: Find reflection usages. The reflective access in test code the rewrite replaces, from
 * the language server (glassbox.reflectionUsages), as diagnostics in the Problems view, each with
 * the rewrite as its quick fix; a listed document is checked again when it changes.
 */
function watchReflectionUsages(context) {
  const collection = vscode.languages.createDiagnosticCollection('glassbox-reflection');
  const timers = new Map();
  // A sequence number per document, as for the declarations: an answer to an older request cannot
  // overwrite a newer one, nor the result of a search that came after it.
  const sequences = new Map();
  const usages = (...uri) =>
    vscode.commands.executeCommand('java.execute.workspaceCommand', fixes.REFLECTION_USAGES, ...uri);
  const toDiagnostic = (usage) => {
    const { start, end } = usage.range;
    const diagnostic = new vscode.Diagnostic(
      new vscode.Range(start.line, start.character, end.line, end.character),
      usage.message,
      vscode.DiagnosticSeverity.Information);
    diagnostic.source = 'GlassBox';
    diagnostic.code = fixes.REFLECTION_USAGE;
    return diagnostic;
  };
  const list = async (token) => {
    let found;
    try {
      const cancelled = new Promise((resolve) => token.onCancellationRequested(() => resolve(null)));
      found = await Promise.race([usages(), cancelled]);
    } catch (e) {
      vscode.window.showInformationMessage(
        'GlassBox: the reflection usages could not be listed; the Java language server did not answer the command.');
      return;
    }
    if (found === null || token.isCancellationRequested) return;
    found = found || [];
    const byUri = new Map();
    for (const usage of found) {
      if (!byUri.has(usage.uri)) byUri.set(usage.uri, []);
      byUri.get(usage.uri).push(toDiagnostic(usage));
    }
    sequences.clear();
    collection.clear();
    byUri.forEach((diagnostics, uri) => collection.set(vscode.Uri.parse(uri), diagnostics));
    if (found.length === 0) {
      vscode.window.showInformationMessage('GlassBox: no reflection in test code that GlassBox can replace.');
      return;
    }
    await vscode.commands.executeCommand('workbench.actions.view.problems');
    vscode.window.showInformationMessage(
      `GlassBox: ${found.length === 1 ? '1 reflection usage' : `${found.length} reflection usages`}`
        + ' in test code can be plain Java; see the Problems view.');
  };
  const find = () => vscode.window.withProgress(
    {
      location: vscode.ProgressLocation.Notification,
      title: 'GlassBox: finding reflection usages',
      cancellable: true,
    },
    (progress, token) => list(token));
  const refresh = async (document) => {
    const key = document.uri.toString();
    const sequence = (sequences.get(key) || 0) + 1;
    sequences.set(key, sequence);
    let found;
    try {
      found = (await usages(key)) || [];
    } catch (e) {
      return;
    }
    if (sequences.get(key) !== sequence) {
      return; // superseded by a later refresh of the same document or a new search
    }
    if (found.length === 0) {
      collection.delete(document.uri);
    } else {
      collection.set(document.uri, found.map(toDiagnostic));
    }
  };
  context.subscriptions.push(
    collection,
    vscode.commands.registerCommand(FIND_REFLECTION_USAGES, find),
    vscode.workspace.onDidChangeTextDocument(({ document }) => {
      if (collection.has(document.uri)) {
        debounce(timers, document.uri.toString(), 500, () => refresh(document));
      }
    }),
    { dispose: () => timers.forEach((_, key) => cancel(timers, key)) });
}

function toAction(fix, kind, diagnostics) {
  const listed = diagnostics.filter((d) => d.code === fixes.REFLECTION_USAGE);
  const quickFix = kind === 'access' || kind === 'attributes' || listed.length > 0;
  const action = new vscode.CodeAction(
    fix.title,
    quickFix ? vscode.CodeActionKind.QuickFix : vscode.CodeActionKind.RefactorRewrite);
  const edit = new vscode.WorkspaceEdit();
  for (const change of fix.changes) {
    const { start, end } = change.range;
    const range = new vscode.Range(start.line, start.character, end.line, end.character);
    if (change.snippet !== undefined && vscode.SnippetTextEdit) {
      // Values the author has to fill: the caret goes into the first, Tab to the next.
      // keepWhitespace: VS Code otherwise adds the indentation of the line the edit starts on to
      // every later line of a multi-line snippet, which already carries its own.
      const snippet = new vscode.SnippetTextEdit(range, new vscode.SnippetString(change.snippet));
      snippet.keepWhitespace = true;
      edit.set(vscode.Uri.parse(change.uri), [snippet]);
    } else {
      edit.replace(vscode.Uri.parse(change.uri), range, change.newText);
    }
  }
  action.edit = edit;
  if (kind === 'access') {
    action.diagnostics = diagnostics.filter(
      (d) => fixes.NOT_VISIBLE.has(String(typeof d.code === 'object' ? d.code.value : d.code)));
    action.isPreferred = true;
  } else if (kind === 'attributes') {
    action.diagnostics = diagnostics.filter((d) => fixes.MISSING_ATTRIBUTES.test(d.message || ''));
    action.isPreferred = true;
  } else if (listed.length > 0) {
    action.diagnostics = listed;
  }
  return action;
}

function agentCopyFailed() {
  return `GlassBox: the agent could not be copied to ${os.homedir()}; the Java language server is`
    + ' left as it is. The other GlassBox features work without it.';
}

/** The stable location of the agent, or null (and a warning) if it cannot be put there. */
function stableAgent(context) {
  const bundled = context.asAbsolutePath('agent/glassbox-jdt.jar');
  // A per-user location under the home directory instead of the extension's own install path,
  // which differs per machine and per update. The file name carries the version: a newer extension
  // finds the setting pointing to an older one and offers to update it.
  try {
    return setup.stableAgentPath(bundled, `glassbox-jdt-${version}.jar`, os.homedir());
  } catch (e) {
    console.error('GlassBox:', e);
    vscode.window.showWarningMessage(agentCopyFailed());
    return null;
  }
}

async function activate(context) {
  const agent = stableAgent(context);
  context.subscriptions.push(
    vscode.commands.registerCommand('glassbox.enable', () => agent
      ? enable(agent, context, ADD_QUESTION)
      : vscode.window.showWarningMessage(agentCopyFailed())),
    vscode.commands.registerCommand('glassbox.disable', disable),
    vscode.languages.registerCodeActionsProvider(
      { language: 'java', scheme: 'file' },
      new GlassBoxCodeActions(),
      { providedCodeActionKinds: [vscode.CodeActionKind.QuickFix, vscode.CodeActionKind.RefactorRewrite] }));
  context.subscriptions.push(
    vscode.commands.registerCommand(OPEN_CHOSEN, openChosen),
    vscode.languages.registerCompletionItemProvider(
      { language: 'java', scheme: 'file' }, new GlassBoxCompletions(), '.'),
    vscode.languages.registerCompletionItemProvider(
      { language: 'java', scheme: 'file' }, new GlassBoxAnnotationCompletions(), '"', '=', ' '));
  watchDeclarations(context);
  watchReflectionUsages(context);
  context.subscriptions.push(
    vscode.languages.registerCodeLensProvider(
      { language: 'java', scheme: 'file' }, new GlassBoxCodeLenses()));
  // Every Java launch, also those of the Test Runner for Java, passes here before it starts.
  context.subscriptions.push(
    vscode.debug.registerDebugConfigurationProvider('java', {
      resolveDebugConfigurationWithSubstitutedVariables: (folder, config) =>
        testClasspath.resolve(
          config, vscode.commands.executeCommand, (m) => vscode.window.showWarningMessage(m)),
    }));
  const decision = agent
    ? setup.plan(
      settings(), agent, context.globalState.get(DECLINED, false),
      context.workspaceState.get(OVERRIDE_DECLINED, false))
    : { action: 'none' };
  if (decision.action === 'ask') {
    // Not awaited: activation must not stay pending until the user answers the prompt.
    const prompt = decision.move
      ? moveAgent(agent)
      : decision.outdated
      ? updateAgent(agent, context)
      : decision.override
      ? offerOverride(agent, context)
      : enable(agent, context, ADD_QUESTION);
    prompt.catch((e) => console.error('GlassBox:', e));
  }
}

function deactivate() {}

module.exports = { activate, deactivate };
