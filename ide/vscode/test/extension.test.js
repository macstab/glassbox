'use strict';

// The activation of the extension against a stand-in of the VS Code API.
const test = require('node:test');
const assert = require('node:assert');
const Module = require('module');

function fakeVscode({ answers, global, workspace, folders = true }) {
  const state = { global, workspace, messages: [], reloads: 0 };
  const api = {
    ConfigurationTarget: { Global: 1, Workspace: 2 },
    CodeActionKind: { QuickFix: 'quickfix', RefactorRewrite: 'refactor.rewrite' },
    workspace: {
      workspaceFolders: folders ? [{}] : undefined,
      textDocuments: [],
      onDidOpenTextDocument: () => ({}),
      onDidSaveTextDocument: () => ({}),
      onDidChangeTextDocument: () => ({}),
      onDidCloseTextDocument: () => ({}),
      getConfiguration: () => ({
        inspect: () => ({ globalValue: state.global, workspaceValue: state.workspace }),
        update: async (key, value, target) => {
          if (target === 1) state.global = value;
          else state.workspace = value;
        },
      }),
    },
    window: {
      showInformationMessage: async (message, ...choices) => {
        state.messages.push({ message, choices });
        return answers.shift();
      },
    },
    commands: {
      registerCommand: () => ({}),
      executeCommand: async (command) => {
        if (command === 'workbench.action.reloadWindow') state.reloads++;
      },
    },
    languages: {
      registerCodeActionsProvider: () => ({}),
      registerCodeLensProvider: () => ({}),
      createDiagnosticCollection: () => ({ set() {}, delete() {}, dispose() {} }),
    },
  };
  return { api, state };
}

function load(api) {
  const original = Module._load;
  Module._load = function (request, ...rest) {
    return request === 'vscode' ? api : original.call(this, request, ...rest);
  };
  delete require.cache[require.resolve('../extension.js')];
  try {
    return require('../extension.js');
  } finally {
    Module._load = original;
  }
}

function context() {
  const values = new Map();
  return {
    subscriptions: [],
    asAbsolutePath: (p) => `/ext/glassbox-0.2.0/${p}`,
    globalState: { get: (k, d) => (values.has(k) ? values.get(k) : d), update: async (k, v) => values.set(k, v) },
    values,
  };
}

test('asks before adding the agent and adds it where the user chose', async () => {
  const { api, state } = fakeVscode({ answers: ['This Workspace Only', 'Reload Window'], global: '-Xmx2G' });
  await load(api).activate(context());

  assert.deepStrictEqual(state.messages[0].choices,
    ['For All Projects', 'This Workspace Only', 'Not Now', 'Never']);
  assert.strictEqual(state.global, '-Xmx2G');
  assert.strictEqual(state.workspace, '-javaagent:/ext/glassbox-0.2.0/agent/glassbox-jdt.jar');
  assert.strictEqual(state.reloads, 1);
});

test('"Not Now" changes nothing and asks again next time; "Never" stops asking', async () => {
  const ctx = context();
  const first = fakeVscode({ answers: ['Not Now'], global: undefined });
  await load(first.api).activate(ctx);
  assert.strictEqual(first.state.global, undefined);

  const second = fakeVscode({ answers: ['Never'], global: undefined });
  await load(second.api).activate(ctx);
  const third = fakeVscode({ answers: [], global: undefined });
  await load(third.api).activate(ctx);

  assert.strictEqual(second.state.messages.length, 1);
  assert.strictEqual(third.state.messages.length, 0);
});

test('an updated extension moves its agent without asking, in the same scope', async () => {
  const { api, state } = fakeVscode({
    answers: [],
    global: '-Xmx2G -javaagent:/ext/glassbox-0.1.0/agent/glassbox-jdt.jar',
  });
  await load(api).activate(context());

  assert.strictEqual(state.global, '-Xmx2G -javaagent:/ext/glassbox-0.2.0/agent/glassbox-jdt.jar');
  assert.ok(state.messages.every((m) => !m.choices.includes('Never')));
});

test('without a workspace folder only the global choice is offered', async () => {
  const { api, state } = fakeVscode({ answers: [], global: undefined, folders: false });
  await load(api).activate(context());
  assert.deepStrictEqual(state.messages[0].choices, ['For All Projects', 'Not Now', 'Never']);
});
