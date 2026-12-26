'use strict';

// The activation of the extension against a stand-in of the VS Code API.
const test = require('node:test');
const assert = require('node:assert');
const Module = require('module');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { version } = require('../package.json');

const delay = (ms) => new Promise((r) => setTimeout(r, ms));

function range(l1, c1, l2, c2) {
  return { start: { line: l1, character: c1 }, end: { line: l2, character: c2 } };
}

function fakeVscode(
  { answers = [], global, workspace, folder, defaultValue, folders = true, executeCommand } = {}) {
  const state =
    { global, workspace, folder, messages: [], errors: [], warnings: [], reloads: 0, diagnostics: new Map() };
  // What the Java language server gets: the narrowest scope that is set replaces the others.
  state.effective = () => [state.folder, state.workspace, state.global, defaultValue]
    .find((value) => value !== undefined);
  const handlers = {};
  const api = {
    ConfigurationTarget: { Global: 1, Workspace: 2, WorkspaceFolder: 3 },
    CodeActionKind: { QuickFix: 'quickfix', RefactorRewrite: 'refactor.rewrite' },
    DiagnosticSeverity: { Error: 1, Warning: 2, Information: 3 },
    Diagnostic: class {
      constructor(range, message, severity) {
        this.range = range;
        this.message = message;
        this.severity = severity;
      }
    },
    Range: class {
      constructor(l1, c1, l2, c2) {
        this.start = { line: l1, character: c1 };
        this.end = { line: l2, character: c2 };
      }
    },
    Location: class {
      constructor(uri, range) {
        this.uri = uri;
        this.range = range;
      }
    },
    CodeAction: class {
      constructor(title, kind) {
        this.title = title;
        this.kind = kind;
      }
    },
    WorkspaceEdit: class {
      replace() {}
    },
    CodeLens: class {
      constructor(range) {
        this.range = range;
      }
    },
    Uri: { parse: (s) => ({ toString: () => s }) },
    workspace: {
      workspaceFolders: folders ? [{}] : undefined,
      textDocuments: [],
      onDidOpenTextDocument: (fn) => {
        handlers.open = fn;
        return { dispose() {} };
      },
      onDidSaveTextDocument: (fn) => {
        handlers.save = fn;
        return { dispose() {} };
      },
      onDidChangeTextDocument: (fn) => {
        const previous = handlers.change;
        handlers.change = previous ? (event) => { previous(event); fn(event); } : fn;
        return { dispose() {} };
      },
      onDidCloseTextDocument: (fn) => {
        handlers.close = fn;
        return { dispose() {} };
      },
      getConfiguration: () => ({
        inspect: () => ({
          defaultValue,
          globalValue: state.global,
          workspaceValue: state.workspace,
          workspaceFolderValue: state.folder,
        }),
        update: async (key, value, target) => {
          if (target === 1) state.global = value;
          else if (target === 3) state.folder = value;
          else state.workspace = value;
        },
      }),
    },
    ProgressLocation: { Notification: 15 },
    window: {
      withProgress: async function (options, task) {
        const listeners = [];
        const token = {
          isCancellationRequested: false,
          onCancellationRequested: (fn) => listeners.push(fn),
        };
        state.progress = { options, cancel: () => { token.isCancellationRequested = true; listeners.forEach((fn) => fn()); } };
        return task({ report() {} }, token);
      },
      showErrorMessage: async (message) => {
        state.errors.push(message);
      },
      showWarningMessage: async (message) => {
        state.warnings.push(message);
      },
      showInformationMessage: async (message, ...choices) => {
        state.messages.push({ message, choices });
        return answers.shift();
      },
    },
    commands: {
      registerCommand: (id, fn) => {
        handlers[id] = fn;
        return {};
      },
      executeCommand:
        executeCommand
        || (async (command) => {
          if (command === 'workbench.action.reloadWindow') state.reloads++;
        }),
    },
    debug: {
      registerDebugConfigurationProvider: (type, provider) => {
        handlers.debug = { type, provider };
        return { dispose() {} };
      },
    },
    languages: {
      registerCodeActionsProvider: (selector, provider) => {
        handlers.codeActions = provider;
        return { dispose() {} };
      },
      registerCompletionItemProvider: (selector, provider) => {
        (handlers.completions = handlers.completions || []).push(provider);
        return {};
      },
      registerCodeLensProvider: (selector, provider) => {
        handlers.codeLens = provider;
        return { dispose() {} };
      },
      createDiagnosticCollection: () => ({
        set: (uri, diagnostics) => state.diagnostics.set(uri.toString(), diagnostics),
        delete: (uri) => state.diagnostics.delete(uri.toString()),
        has: (uri) => state.diagnostics.has(uri.toString()),
        clear: () => state.diagnostics.clear(),
        dispose() {},
      }),
    },
  };
  return { api, state, handlers };
}

function fakeDocument(uri, text, { isClosed = false } = {}) {
  return {
    languageId: 'java',
    uri: { toString: () => uri, scheme: 'file', fsPath: uri.replace('file://', '') },
    getText: () => text,
    isClosed,
  };
}

function load(api, extensionVersion) {
  const original = Module._load;
  Module._load = function (request, ...rest) {
    if (extensionVersion && request === './package.json') {
      return { version: extensionVersion };
    }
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
  const workspaceValues = new Map();
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'glassbox-ext-'));
  fs.mkdirSync(path.join(root, 'agent'), { recursive: true });
  fs.writeFileSync(path.join(root, 'agent', 'glassbox-jdt.jar'), 'agent bytes');
  return {
    subscriptions: [],
    asAbsolutePath: (p) => path.join(root, p),
    globalState: {
      get: (k, d) => (values.has(k) ? values.get(k) : d),
      update: async (k, v) => values.set(k, v),
    },
    workspaceState: {
      get: (k, d) => (workspaceValues.has(k) ? workspaceValues.get(k) : d),
      update: async (k, v) => workspaceValues.set(k, v),
    },
    values,
    workspaceValues,
  };
}

/** Runs fn with a fresh, temporary home directory, so the agent is copied there and not into the
 * developer's real one; cleaned up afterwards. */
function withHome(fn) {
  return async () => {
    const home = fs.mkdtempSync(path.join(os.tmpdir(), 'glassbox-home-'));
    const original = process.env.HOME;
    process.env.HOME = home;
    try {
      await fn(home);
    } finally {
      process.env.HOME = original;
      fs.rmSync(home, { recursive: true, force: true });
    }
  };
}

const OVERRIDE_QUESTION =
  'GlassBox: this workspace sets java.jdt.ls.vmargs, which replaces your user settings, so the'
  + ' GlassBox agent is not used here. Move the workspace arguments into your user settings?';

function stablePath(home, extensionVersion = version) {
  return path.join(home, '.glassbox', 'agents', `glassbox-jdt-${extensionVersion}.jar`);
}

test(
  'asks before adding the agent; a workspace value that replaces the user value is offered a move',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Add', 'Move', 'Reload Window'],
      global: '-Xmx2G',
      workspace: '-Xmx1G',
    });
    await load(api).activate(context());
    await delay(0); // the prompt is not awaited by activate(); let it run

    assert.deepStrictEqual(state.messages[0].choices, ['Add', 'Not Now', "Don't Ask Again"]);
    assert.strictEqual(state.messages[1].message, OVERRIDE_QUESTION);
    assert.deepStrictEqual(state.messages[1].choices, ['Move', 'Not Now', "Don't Ask Again"]);
    assert.strictEqual(state.effective(), `-Xmx2G -Xmx1G -javaagent:${stablePath(home)}`);
    assert.strictEqual(state.workspace, undefined);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'adding the agent keeps the default arguments of the Java extension',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Add', 'Reload Window'],
      defaultValue: '-XX:+UseParallelGC -Xmx1G',
    });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.global, `-XX:+UseParallelGC -Xmx1G -javaagent:${stablePath(home)}`);
  }),
);

test(
  'an old agent in the workspace settings is moved: the effective value has the new agent and the other arguments',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Move', 'Reload Window'],
      global: '-Xmx4G',
      workspace: '-Xmx2G -javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar',
    });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.workspace, undefined);
    assert.strictEqual(state.effective(), `-Xmx4G -Xmx2G -javaagent:${stablePath(home)}`);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'moving an agent that is alone in the workspace settings removes the workspace value',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Move', 'Reload Window'],
      defaultValue: '-Xmx1G',
      workspace: `-javaagent:${stablePath(home)}`,
    });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.workspace, undefined);
    assert.strictEqual(state.effective(), `-Xmx1G -javaagent:${stablePath(home)}`);
  }),
);

test(
  'a workspace value without the agent, the agent in the user value: offer, and the move merges',
  withHome(async (home) => {
    const agent = `-javaagent:${stablePath(home)}`;
    const { api, state } = fakeVscode({
      answers: ['Move', 'Reload Window'],
      global: `-Xmx4G ${agent}`,
      workspace: '-Xmx2G -Xmx4G',
    });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.messages[0].message, OVERRIDE_QUESTION);
    assert.strictEqual(state.workspace, undefined);
    assert.strictEqual(state.effective(), `-Xmx4G -Xmx2G -Xmx4G ${agent}`);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'a workspace folder value that replaces the user value is moved too',
  withHome(async (home) => {
    const agent = `-javaagent:${stablePath(home)}`;
    const { api, state } = fakeVscode({
      answers: ['Move', 'Reload Window'],
      global: agent,
      folder: '-Xmx2G',
    });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.folder, undefined);
    assert.strictEqual(state.effective(), `-Xmx2G ${agent}`);
  }),
);

test(
  'declining the override move warns once that GlassBox is not active here, and asks again next time',
  withHome(async (home) => {
    const agent = `-javaagent:${stablePath(home)}`;
    const ctx = context();
    const { api, state } = fakeVscode({ answers: ['Not Now'], global: agent, workspace: '-Xmx2G' });
    await load(api).activate(ctx);
    await delay(0);

    assert.strictEqual(state.warnings.length, 1);
    assert.match(state.warnings[0], /GlassBox is not active in this workspace/);
    assert.strictEqual(state.workspace, '-Xmx2G');
    assert.strictEqual(state.global, agent);

    const again = fakeVscode({ answers: ['Not Now'], global: agent, workspace: '-Xmx2G' });
    await load(again.api).activate(ctx);
    await delay(0);
    assert.strictEqual(again.state.messages.length, 1);
  }),
);

test(
  "\"Don't Ask Again\" on the override is remembered for this workspace only: warned once, then silent",
  withHome(async (home) => {
    const agent = `-javaagent:${stablePath(home)}`;
    const ctx = context();
    const first = fakeVscode({
      answers: ["Don't Ask Again"], global: agent, workspace: '-Xmx2G' });
    await load(first.api).activate(ctx);
    await delay(0);
    assert.strictEqual(first.state.warnings.length, 1);
    assert.strictEqual(ctx.workspaceValues.get('glassbox.overrideDeclined'), true);
    assert.strictEqual(ctx.values.has('glassbox.overrideDeclined'), false);

    const second = fakeVscode({ answers: [], global: agent, workspace: '-Xmx2G' });
    await load(second.api).activate(ctx);
    await delay(0);
    assert.strictEqual(second.state.messages.length, 0);
    assert.strictEqual(second.state.warnings.length, 0);
  }),
);

test(
  'without a workspace value the agent in the user settings needs no prompt',
  withHome(async (home) => {
    const { api, state } = fakeVscode({ answers: [], global: `-javaagent:${stablePath(home)}` });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.messages.length, 0);
    assert.strictEqual(state.warnings.length, 0);
  }),
);

test(
  'declining the move leaves both settings as they were',
  withHome(async () => {
    const workspace = '-javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar';
    const { api, state } = fakeVscode({ answers: ['Not Now'], global: '-Xmx4G', workspace });
    await load(api).activate(context());
    await delay(0);

    assert.strictEqual(state.workspace, workspace);
    assert.strictEqual(state.global, '-Xmx4G');
  }),
);

test(
  'an agent that cannot be copied warns once and the other features are still registered',
  withHome(async () => {
    const ctx = context();
    fs.rmSync(ctx.asAbsolutePath('agent/glassbox-jdt.jar'));
    const { api, state, handlers } = fakeVscode({ answers: [] });
    await load(api).activate(ctx);
    await delay(0);

    assert.strictEqual(state.warnings.length, 1);
    assert.strictEqual(state.messages.length, 0);
    assert.ok(handlers.codeActions && handlers.codeLens && handlers.debug);
    assert.strictEqual(typeof handlers['glassbox.disable'], 'function');
  }),
);

test(
  'the enable command asks what the buttons answer, and says when the agent copy failed',
  withHome(async () => {
    const asked = fakeVscode({ answers: [], global: '-Xmx2G' });
    await load(asked.api).activate(context());
    await delay(0);
    asked.state.messages.length = 0;
    await asked.handlers['glassbox.enable']();

    assert.strictEqual(
      asked.state.messages[0].message,
      'GlassBox: add the agent to the Java language server, so test code sees opened members'
        + ' without errors?');
    assert.deepStrictEqual(asked.state.messages[0].choices, ['Add', 'Not Now', "Don't Ask Again"]);

    const ctx = context();
    fs.rmSync(ctx.asAbsolutePath('agent/glassbox-jdt.jar'));
    const failed = fakeVscode({ answers: [] });
    await load(failed.api).activate(ctx);
    await delay(0);
    failed.state.warnings.length = 0;
    await failed.handlers['glassbox.enable']();

    assert.strictEqual(failed.state.messages.length, 0);
    assert.strictEqual(failed.state.warnings.length, 1);
  }),
);

test(
  'removing the agent clears a user value that is only the Java extension default again',
  withHome(async (home) => {
    const { api, state, handlers } = fakeVscode({
      answers: ['Reload Window'],
      defaultValue: '-XX:+UseParallelGC -Xmx1G',
      global: `-XX:+UseParallelGC -Xmx1G -javaagent:${stablePath(home)}`,
    });
    await load(api).activate(context());
    await delay(0);
    await handlers['glassbox.disable']();

    assert.strictEqual(state.global, undefined);
  }),
);

test(
  'removing the agent keeps the other arguments the user has set',
  withHome(async (home) => {
    const { api, state, handlers } = fakeVscode({
      answers: ['Reload Window'],
      defaultValue: '-Xmx1G',
      global: `-Xmx4G -javaagent:${stablePath(home)}`,
    });
    await load(api).activate(context());
    await delay(0);
    await handlers['glassbox.disable']();

    assert.strictEqual(state.global, '-Xmx4G');
  }),
);

test(
  '"Not Now" changes nothing and asks again next time; "Don\'t Ask Again" stops asking',
  withHome(async () => {
    const ctx = context();
    const first = fakeVscode({ answers: ['Not Now'], global: undefined });
    await load(first.api).activate(ctx);
    await delay(0);
    assert.strictEqual(first.state.global, undefined);

    const second = fakeVscode({ answers: ["Don't Ask Again"], global: undefined });
    await load(second.api).activate(ctx);
    await delay(0);
    const third = fakeVscode({ answers: [], global: undefined });
    await load(third.api).activate(ctx);
    await delay(0);

    assert.strictEqual(second.state.messages.length, 1);
    assert.strictEqual(third.state.messages.length, 0);
  }),
);

test(
  'an older GlassBox agent is only updated once the user agrees, in the same scope',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Update', 'Reload Window'],
      global: '-Xmx2G -javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar',
    });
    await load(api, '1.2.3').activate(context());
    await delay(0);

    assert.ok(state.messages.every((m) => !m.choices.includes("Don't Ask Again")));
    assert.strictEqual(state.global, `-Xmx2G -javaagent:${stablePath(home, '1.2.3')}`);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'declining the update of an older agent leaves the setting as it was',
  withHome(async () => {
    const old = '-Xmx2G -javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar';
    const { api, state } = fakeVscode({ answers: ['Not Now'], global: old });
    await load(api, '1.2.3').activate(context());
    await delay(0);

    assert.strictEqual(state.global, old);
  }),
);

test(
  'closing a document cancels its pending refresh; no stale diagnostics appear',
  withHome(async () => {
    let calls = 0;
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd !== 'glassbox.declarations') return undefined;
        calls++;
        return [{ range: range(0, 0, 0, 1), severity: 1, message: 'problem' }];
      },
    });
    await load(api).activate(context());
    const doc = fakeDocument('file:///A.java', 'class A { /* GlassBox */ }');
    handlers.change({ document: doc }); // schedules a refresh in 500ms
    doc.isClosed = true;
    handlers.close(doc); // cancels it before it fires

    await delay(600);

    assert.strictEqual(calls, 0);
    assert.strictEqual(state.diagnostics.has('file:///A.java'), false);
  }),
);

test(
  'a slower response does not overwrite the diagnostics of a newer request',
  withHome(async () => {
    let call = 0;
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd !== 'glassbox.declarations') return undefined;
        call++;
        if (call === 1) {
          await delay(100);
          return [{ range: range(0, 0, 0, 1), severity: 1, message: 'old' }];
        }
        return [{ range: range(0, 0, 0, 1), severity: 1, message: 'new' }];
      },
    });
    await load(api).activate(context());
    const doc = fakeDocument('file:///A.java', 'class A { /* GlassBox */ }');
    const first = handlers.save(doc); // the slow request
    await delay(10);
    const second = handlers.save(doc); // a newer, faster request
    await Promise.all([first, second]);
    await delay(150); // let the slow response arrive too, after the fast one

    assert.strictEqual(state.diagnostics.get('file:///A.java')[0].message, 'new');
  }),
);

test(
  'a response that arrives after the document stopped mentioning GlassBox does not bring its diagnostics back',
  withHome(async () => {
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd !== 'glassbox.declarations') return undefined;
        await delay(100);
        return [{ range: range(0, 0, 0, 1), severity: 1, message: 'old' }];
      },
    });
    await load(api).activate(context());
    const doc = fakeDocument('file:///A.java', 'class A { /* GlassBox */ }');
    const slow = handlers.save(doc); // the request is in flight
    await delay(10);
    doc.getText = () => 'class A {}'; // the user removed every mention
    await handlers.save(doc); // clears the diagnostics
    await slow; // the old response arrives

    assert.strictEqual(state.diagnostics.has('file:///A.java'), false);
  }),
);

test(
  'an already open document retries while the language server is still starting',
  withHome(async () => {
    let calls = 0;
    const doc = fakeDocument('file:///A.java', 'class A { /* GlassBox */ }');
    const { api, state } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd !== 'glassbox.declarations') return undefined;
        calls++;
        if (calls < 2) throw new Error('not ready yet');
        return [];
      },
    });
    api.workspace.textDocuments = [doc];

    await load(api).activate(context());
    await delay(1300); // one backoff of 1000ms

    assert.ok(calls >= 2, `retried: ${calls}`);
    assert.ok(state.diagnostics.has('file:///A.java'));
  }),
);

test(
  'missing attributes are added as a snippet, the caret in the first value to fill',
  withHome(async () => {
    const requests = [];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.fixes' || args[3] !== 'attributes') return [];
        requests.push(args);
        return [{
          title: 'Add missing GlassBox attributes',
          changes: [{
            uri: 'file:///A.java',
            range: range(0, 19, 0, 19),
            newText: '(value = "")',
            snippet: '(value = "$1")',
          }],
        }];
      },
    });
    class Edit {
      constructor() {
        this.entries = [];
      }
      set(uri, edits) {
        this.entries.push(...edits);
      }
      replace(uri, r, text) {
        this.entries.push({ range: r, text });
      }
    }
    Object.assign(api, {
      CodeAction: class {
        constructor(title, kind) {
          this.title = title;
          this.kind = kind;
        }
      },
      WorkspaceEdit: Edit,
      SnippetString: class {
        constructor(value) {
          this.value = value;
        }
      },
      SnippetTextEdit: class {
        constructor(r, snippet) {
          this.range = r;
          this.snippet = snippet;
        }
      },
    });
    await load(api).activate(context());
    const text = 'class A { @GlassBox int x; }';
    const diagnostic = {
      range: range(0, 10, 0, 19),
      message: '[GB0110] accept = [OVERRIDE] requires a reason in @GlassBox("...")',
    };
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => text,
      offsetAt: (position) => position.character,
    };

    const actions = await handlers.codeActions.provideCodeActions(
      document, range(0, 12, 0, 12), { diagnostics: [diagnostic] });

    // Only the attributes are asked of the server; the optional audit waits for its resolve.
    assert.deepStrictEqual(requests, [['file:///A.java', 10, 9, 'attributes']]);
    assert.strictEqual(actions.length, 2);
    assert.strictEqual(actions[1].title, 'Add @GlassBoxAudit');
    assert.strictEqual(actions[0].kind, 'quickfix');
    assert.deepStrictEqual(actions[0].diagnostics, [diagnostic]);
    assert.strictEqual(actions[0].edit.entries[0].snippet.value, '(value = "$1")');
    // VS Code would indent the later lines of a multi-line snippet by the line the edit starts on.
    assert.strictEqual(actions[0].edit.entries[0].keepWhitespace, true);
  }),
);

test(
  'the optional audit is a refactoring of an opened element, with the caret in the ticket',
  withHome(async () => {
    const requests = [];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.fixes') return [];
        requests.push(args);
        return args[3] === 'audit'
          ? [{
            title: 'Add @GlassBoxAudit',
            changes: [{
              uri: 'file:///A.java',
              range: range(0, 10, 0, 10),
              newText: '@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "") ',
              snippet: '@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "$1") ',
            }],
          }]
          : [];
      },
    });
    class Edit {
      constructor() {
        this.entries = [];
      }
      set(uri, edits) {
        this.entries.push(...edits);
      }
      replace(uri, r, text) {
        this.entries.push({ range: r, text });
      }
    }
    Object.assign(api, {
      CodeAction: class {
        constructor(title, kind) {
          this.title = title;
          this.kind = kind;
        }
      },
      WorkspaceEdit: Edit,
      SnippetString: class {
        constructor(value) {
          this.value = value;
        }
      },
      SnippetTextEdit: class {
        constructor(r, snippet) {
          this.range = r;
          this.snippet = snippet;
        }
      },
    });
    await load(api).activate(context());
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => 'class A { @GlassBox("why") int x; }',
      offsetAt: (position) => position.character,
    };

    const actions = await handlers.codeActions.provideCodeActions(
      document, range(0, 12, 0, 12), { diagnostics: [] });

    // Offered cheaply: the language server computes the edit only when the action is resolved.
    assert.deepStrictEqual(requests, []);
    assert.strictEqual(actions.length, 1);
    assert.strictEqual(actions[0].title, 'Add @GlassBoxAudit');
    assert.strictEqual(actions[0].kind, 'refactor.rewrite');
    assert.strictEqual(actions[0].edit, undefined);

    const resolved = await handlers.codeActions.resolveCodeAction(actions[0]);

    assert.deepStrictEqual(requests, [['file:///A.java', 12, 0, 'audit']]);
    assert.strictEqual(resolved, actions[0]);
    assert.ok(resolved.edit.entries[0].snippet.value.includes('ticket = "$1"'));
    assert.strictEqual(resolved.edit.entries[0].snippet.value, '@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "$1") ');
  }),
);

test(
  'a suggestion that needs an import is inserted short, with the import as an additional edit',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd !== 'glassbox.annotationCompletions') return [];
        return {
          start: { line: 2, character: 22 },
          items: [
            {
              label: 'Conflict.FRAMEWORK',
              text: 'com.macstab.glassbox.api.Conflict.FRAMEWORK',
              shortText: 'Conflict.FRAMEWORK',
              importEdit: {
                start: { line: 1, character: 0 },
                newText: 'import com.macstab.glassbox.api.Conflict;\n',
              },
            },
            { label: '1.3.0', text: '1.3.0' },
          ],
        };
      },
    });
    Object.assign(api, {
      CompletionItem: class {
        constructor(label, kind) {
          this.label = label;
          this.kind = kind;
        }
      },
      CompletionItemKind: { EnumMember: 19 },
      Position: class {
        constructor(line, character) {
          this.line = line;
          this.character = character;
        }
      },
      TextEdit: { insert: (position, newText) => ({ position, newText }) },
    });
    await load(api).activate(context());
    const provider = handlers.completions[handlers.completions.length - 1];
    const text = 'package a;\n\n@GlassBoxFor(accept = ) class A {}';
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => text,
      offsetAt: () => 34,
    };

    const [short, plain] = await provider.provideCompletionItems(document, { line: 2, character: 22 });

    assert.strictEqual(short.insertText, 'Conflict.FRAMEWORK');
    assert.strictEqual(short.additionalTextEdits.length, 1);
    const [edit] = short.additionalTextEdits;
    assert.deepStrictEqual([edit.position.line, edit.position.character], [1, 0]);
    assert.strictEqual(edit.newText, 'import com.macstab.glassbox.api.Conflict;\n');
    assert.strictEqual(plain.insertText, '1.3.0');
    assert.strictEqual(plain.additionalTextEdits, undefined);
  }),
);

test(
  'inside GlassBox annotations the suggestions of the language server replace what is typed',
  withHome(async () => {
    const asked = [];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.annotationCompletions') return [];
        asked.push(args);
        return {
          start: { line: 0, character: 33 },
          items: [{ label: '1.3.0', text: '1.3.0' }, { label: '2.0.0', text: '2.0.0' }],
        };
      },
    });
    Object.assign(api, {
      CompletionItem: class {
        constructor(label, kind) {
          this.label = label;
          this.kind = kind;
        }
      },
      CompletionItemKind: { EnumMember: 19 },
      Position: class {
        constructor(line, character) {
          this.line = line;
          this.character = character;
        }
      },
    });
    await load(api).activate(context());
    const provider = handlers.completions[handlers.completions.length - 1];
    const text = 'class A { @GlassBox(until = "1.") int x; }';
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => text,
      offsetAt: (position) => position.character,
    };

    const items = await provider.provideCompletionItems(document, { line: 0, character: 32 });

    assert.deepStrictEqual(asked, [['file:///A.java', 32]]);
    assert.deepStrictEqual(items.map((i) => i.insertText), ['1.3.0', '2.0.0']);
    assert.strictEqual(items[0].range.start.character, 33);
    // Outside the arguments of a GlassBox annotation the language server is not asked.
    const elsewhere = {
      uri: { toString: () => 'file:///B.java' },
      getText: () => 'class B { int x = 1; }',
      offsetAt: (position) => position.character,
    };
    assert.deepStrictEqual(
      await provider.provideCompletionItems(elsewhere, { line: 0, character: 20 }), []);
    assert.strictEqual(asked.length, 1);
  }),
);

test(
  'documents open at startup are checked once the Java language server is ready',
  withHome(async () => {
    let calls = 0;
    let ready;
    const doc = fakeDocument('file:///A.java', 'class A { /* GlassBox */ }');
    const { api, state } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd === 'glassbox.declarations') calls++;
        return [];
      },
    });
    api.workspace.textDocuments = [doc];
    api.extensions = {
      getExtension: (id) =>
        id === 'redhat.java'
          ? { activate: async () => ({ serverReady: () => new Promise((r) => { ready = r; }) }) }
          : undefined,
    };

    await load(api).activate(context());
    await delay(50);
    assert.strictEqual(calls, 0, 'not before the server is ready');

    ready(true);
    await delay(50);
    assert.strictEqual(calls, 1);
    assert.ok(state.diagnostics.has('file:///A.java'));
  }),
);

test(
  'the code lens resolves its uses with glassbox.uses, at the position of the member',
  withHome(async () => {
    const requests = [];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        requests.push([cmd, args]);
        if (cmd === 'glassbox.opened') {
          return [{ range: range(2, 2, 2, 7), message: 'Opened for tests by @GlassBox' }];
        }
        if (cmd === 'glassbox.uses') {
          return [{ uri: 'file:///CalcTest.java', range: range(5, 0, 5, 5) }];
        }
        return undefined;
      },
    });
    await load(api).activate(context());

    const document = fakeDocument('file:///Calc.java', 'class Calc { /* GlassBox */ }');
    const [lens] = await handlers.codeLens.provideCodeLenses(document);
    assert.strictEqual(lens.message, 'Opened for tests by @GlassBox');
    assert.strictEqual(lens.uses, undefined);

    const resolved = await handlers.codeLens.resolveCodeLens(lens, { isCancellationRequested: false });

    assert.deepStrictEqual(
      requests.find((r) => r[0] === 'glassbox.uses')[1],
      ['file:///Calc.java', { line: 2, character: 2 }],
    );
    assert.strictEqual(resolved.command.title, 'Opened for tests by @GlassBox · 1 use in tests');
    assert.strictEqual(resolved.command.arguments[2].length, 1);
  }),
);

const USAGE =
  "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler checks";

test(
  'GlassBox: Find reflection usages lists them in the Problems view',
  withHome(async () => {
    const requests = [];
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        requests.push([command, cmd, args]);
        if (cmd === 'glassbox.reflectionUsages') {
          return [
            { uri: 'file:///ATest.java', range: range(4, 4, 4, 30), message: USAGE },
            { uri: 'file:///ATest.java', range: range(6, 4, 6, 30), message: USAGE },
            { uri: 'file:///BTest.java', range: range(2, 4, 2, 30), message: USAGE },
          ];
        }
        return undefined;
      },
    });
    await load(api).activate(context());
    state.diagnostics.set('file:///Stale.java', []);

    await handlers['glassbox.findReflectionUsages']();

    // The whole workspace: no document argument.
    assert.deepStrictEqual(
      requests.find((r) => r[1] === 'glassbox.reflectionUsages'),
      ['java.execute.workspaceCommand', 'glassbox.reflectionUsages', []]);
    assert.deepStrictEqual([...state.diagnostics.keys()], ['file:///ATest.java', 'file:///BTest.java']);
    const [first] = state.diagnostics.get('file:///ATest.java');
    assert.deepStrictEqual(
      [first.message, first.source, first.code, first.severity, first.range.start],
      [USAGE, 'GlassBox', 'reflection', 3, { line: 4, character: 4 }]);
    assert.strictEqual(state.diagnostics.get('file:///ATest.java').length, 2);
    assert.ok(requests.some((r) => r[0] === 'workbench.actions.view.problems'));
    assert.strictEqual(
      state.messages.at(-1).message,
      'GlassBox: 3 reflection usages in test code can be plain Java; see the Problems view.');
  }),
);

test(
  'GlassBox: Find reflection usages runs with a cancellable progress and stops when cancelled',
  withHome(async () => {
    let answer;
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: (command, cmd) =>
        cmd === 'glassbox.reflectionUsages' ? new Promise((resolve) => { answer = resolve; }) : undefined,
    });
    await load(api).activate(context());

    const running = handlers['glassbox.findReflectionUsages']();
    assert.strictEqual(state.progress.options.cancellable, true);
    assert.strictEqual(state.progress.options.location, 15);
    state.progress.cancel();
    await running;
    answer([{ uri: 'file:///ATest.java', range: range(4, 4, 4, 30), message: USAGE }]);

    assert.strictEqual(state.diagnostics.size, 0);
    assert.ok(!state.messages.some((m) => m.message.includes('reflection')));
  }),
);

test(
  'GlassBox: Find reflection usages names no cause it does not know when the command fails',
  withHome(async () => {
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => {
        if (cmd === 'glassbox.reflectionUsages') throw new Error('command not found');
        return undefined;
      },
    });
    await load(api).activate(context());

    await handlers['glassbox.findReflectionUsages']();

    assert.strictEqual(
      state.messages.at(-1).message,
      'GlassBox: the reflection usages could not be listed; the Java language server did not answer the command.');
  }),
);

test(
  'GlassBox: Find reflection usages says so when there are none',
  withHome(async () => {
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) => (cmd === 'glassbox.reflectionUsages' ? [] : undefined),
    });
    await load(api).activate(context());

    await handlers['glassbox.findReflectionUsages']();

    assert.strictEqual(state.diagnostics.size, 0);
    assert.strictEqual(
      state.messages.at(-1).message,
      'GlassBox: no reflection in test code that GlassBox can replace.');
  }),
);

test(
  'a document with listed reflection usages is checked again when it changes',
  withHome(async () => {
    const asked = [];
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.reflectionUsages') return undefined;
        asked.push(args);
        return args.length === 0
          ? [{ uri: 'file:///ATest.java', range: range(4, 4, 4, 30), message: USAGE }]
          : [];
      },
    });
    await load(api).activate(context());
    await handlers['glassbox.findReflectionUsages']();

    handlers.change({ document: fakeDocument('file:///Other.java', 'class Other {}') });
    handlers.change({ document: fakeDocument('file:///ATest.java', 'class ATest {}') });
    await delay(600);

    assert.deepStrictEqual(asked, [[], ['file:///ATest.java']]);
    assert.strictEqual(state.diagnostics.has('file:///ATest.java'), false);
  }),
);

test(
  'a listed reflection usage gets the rewrite as its quick fix',
  withHome(async () => {
    const asked = [];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.fixes') return undefined;
        asked.push(args);
        return [{ title: "Replace reflection with direct access to 'Calc.state' (GlassBox)", changes: [] }];
      },
    });
    await load(api).activate(context());
    const text = 'class ATest {\n  void t(Calc c) {\n    setField(c, "state", 3);\n  }\n}\n';
    const document = {
      ...fakeDocument('file:///ATest.java', text),
      offsetAt: (p) => text.split('\n').slice(0, p.line).join('\n').length + 1 + p.character,
    };
    const diagnostic = { code: 'reflection', range: range(2, 4, 2, 27) };

    const [action] = await handlers.codeActions.provideCodeActions(
      document, range(2, 4, 2, 4), { diagnostics: [diagnostic] });

    assert.deepStrictEqual(asked, [['file:///ATest.java', text.indexOf('setField'), 0, 'reflection']]);
    assert.strictEqual(action.kind, 'quickfix');
    assert.deepStrictEqual(action.diagnostics, [diagnostic]);
  }),
);

test(
  'the access fix claims only the access diagnostics it fixes, not an unrelated one next to it',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, uri, start, length, kind) =>
        cmd === 'glassbox.fixes' && kind === 'access'
          ? [{ title: '@GlassBox the accessed member', changes: [] }]
          : undefined,
    });
    await load(api).activate(context());
    const text = 'class ATest {\n  void t(Calc c) {\n    int x = c.state;\n  }\n}\n';
    const document = {
      ...fakeDocument('file:///ATest.java', text),
      offsetAt: (p) => text.split('\n').slice(0, p.line).join('\n').length + 1 + p.character,
    };
    const access = { code: '33554503', range: range(2, 14, 2, 19) };
    const unrelated = { code: '99999999', message: 'cannot find symbol', range: range(2, 14, 2, 19) };

    const actions = await handlers.codeActions.provideCodeActions(
      document, range(2, 14, 2, 14), { diagnostics: [access, unrelated] });

    assert.strictEqual(actions.length, 1);
    assert.deepStrictEqual(actions[0].diagnostics, [access]);
  }),
);

test(
  'the attributes fix claims only the missing-attributes diagnostic, not an unrelated one next to it',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, uri, start, length, kind) =>
        cmd === 'glassbox.fixes' && kind === 'attributes'
          ? [{ title: 'Add missing GlassBox attributes', changes: [] }]
          : undefined,
    });
    await load(api).activate(context());
    const text = 'class A { @GlassBox int x; }';
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => text,
      offsetAt: (position) => position.character,
    };
    const attributes = {
      range: range(0, 10, 0, 19),
      message: '[GB0110] accept = [OVERRIDE] requires a reason in @GlassBox("...")',
    };
    const unrelated = { range: range(0, 10, 0, 19), message: 'cannot find symbol' };

    const actions = await handlers.codeActions.provideCodeActions(
      document, range(0, 12, 0, 12), { diagnostics: [attributes, unrelated] });

    // The second action is the optional audit, which claims no diagnostic.
    assert.strictEqual(actions.length, 2);
    assert.deepStrictEqual(actions[0].diagnostics, [attributes]);
    assert.strictEqual(actions[1].diagnostics, undefined);
  }),
);

test(
  'a reflection usage next to an access error does not become preferred or claim the access error',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, uri, start, length, kind) => {
        if (cmd !== 'glassbox.fixes') return undefined;
        return kind === 'access'
          ? [{ title: '@GlassBox the accessed member', changes: [] }]
          : [{ title: "Replace reflection with direct access to 'Calc.state' (GlassBox)", changes: [] }];
      },
    });
    await load(api).activate(context());
    const text = 'class ATest {\n  void t(Calc c) {\n    setField(c, "state", 3);\n  }\n}\n';
    const document = {
      ...fakeDocument('file:///ATest.java', text),
      offsetAt: (p) => text.split('\n').slice(0, p.line).join('\n').length + 1 + p.character,
    };
    const access = { code: '33554503', range: range(2, 4, 2, 27) };
    const reflection = { code: 'reflection', range: range(2, 4, 2, 27) };

    const actions = await handlers.codeActions.provideCodeActions(
      document, range(2, 4, 2, 4), { diagnostics: [access, reflection] });

    const accessAction = actions.find((a) => a.title === '@GlassBox the accessed member');
    const reflectionAction = actions.find((a) => a.title.startsWith('Replace reflection'));
    assert.strictEqual(accessAction.isPreferred, true);
    assert.strictEqual(reflectionAction.kind, 'quickfix');
    assert.strictEqual(reflectionAction.isPreferred, undefined);
    assert.deepStrictEqual(reflectionAction.diagnostics, [reflection]);
  }),
);

test(
  'test launches get the classpath with the opened classes from the language server',
  withHome(async () => {
    const asked = [];
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:/x/glassbox-jdt.jar',
      executeCommand: async (command, server, ...args) => {
        asked.push([command, server, ...args]);
        return args[0] === 'stale'
          ? {
              warning: 'GlassBox: the opened classes of /stale are older than your code',
              classPaths: args[1],
            }
          : { classPaths: ['/demo/opened', ...args[1]] };
      },
    });
    await load(api).activate(context());

    assert.strictEqual(handlers.debug.type, 'java');
    const resolve = handlers.debug.provider.resolveDebugConfigurationWithSubstitutedVariables;
    const resolved = await resolve(undefined, { projectName: 'demo', classPaths: ['/demo/bin/main'] });
    assert.deepStrictEqual(resolved.classPaths, ['/demo/opened', '/demo/bin/main']);
    assert.deepStrictEqual(asked.at(-1),
      ['java.execute.workspaceCommand', 'glassbox.testClasspath', 'demo', ['/demo/bin/main']]);

    const stale = await resolve(undefined, { projectName: 'stale', classPaths: ['/stale/bin/main'] });
    assert.deepStrictEqual(stale.classPaths, ['/stale/bin/main']);
    assert.deepStrictEqual(state.warnings, ['GlassBox: the opened classes of /stale are older than your code']);
  }));

test(
  'a workspace that declined the move hears only that GlassBox is not active once the agent is added',
  withHome(async (home) => {
    const { api, state } = fakeVscode({ answers: ['Add'], workspace: '-Xmx1G' });
    const ctx = context();
    ctx.workspaceValues.set('glassbox.overrideDeclined', true);
    await load(api).activate(ctx);
    await delay(0);

    // Neither a user value nor a default: the agent is the whole user value.
    assert.strictEqual(state.global, `-javaagent:${stablePath(home)}`);
    assert.strictEqual(state.messages.length, 1, 'the move is not offered again');
    assert.strictEqual(state.warnings.length, 1);
    assert.ok(state.warnings[0].startsWith('GlassBox is not active in this workspace'), state.warnings[0]);
    assert.strictEqual(state.reloads, 0);
  }),
);

for (const [why, answer] of [
  ['fails the command', () => { throw new Error('command not found'); }],
  ['answers nothing', () => null],
]) {
  test(
    `a language server that ${why} offers no fixes and no audit edit`,
    withHome(async () => {
      const { api, handlers } = fakeVscode({
        global: '-javaagent:already/there/glassbox-jdt.jar',
        executeCommand: async (command, cmd) => (cmd === 'glassbox.fixes' ? answer() : undefined),
      });
      await load(api).activate(context());
      const document = {
        uri: { toString: () => 'file:///A.java' },
        getText: () => 'class A { @GlassBox int x; }',
        offsetAt: (position) => position.character,
      };
      const diagnostic = {
        range: range(0, 10, 0, 19),
        message: '[GB0110] accept = [OVERRIDE] requires a reason in @GlassBox("...")',
      };

      const actions = await handlers.codeActions.provideCodeActions(
        document, range(0, 12, 0, 12), { diagnostics: [diagnostic] });

      assert.deepStrictEqual(actions.map((a) => a.title), ['Add @GlassBoxAudit']);
      const resolved = await handlers.codeActions.resolveCodeAction(actions[0]);
      assert.strictEqual(resolved, actions[0]);
      assert.strictEqual(resolved.edit, undefined);
    }),
  );
}

/** A WorkspaceEdit that records its edits. */
class RecordingEdit {
  constructor() {
    this.entries = [];
  }
  set(uri, edits) {
    this.entries.push(...edits.map((edit) => ({ uri: uri.toString(), snippet: edit.snippet })));
  }
  replace(uri, r, text) {
    this.entries.push({ uri: uri.toString(), range: { start: r.start, end: r.end }, text });
  }
}

test(
  'a fix without a snippet replaces its text and claims an access error whose code is an object',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, uri, start, length, kind) =>
        cmd === 'glassbox.fixes' && kind === 'access'
          ? [{
            title: '@GlassBox the accessed member',
            changes: [{ uri: 'file:///Calc.java', range: range(3, 2, 3, 2), newText: '@GlassBox ' }],
          }]
          : undefined,
    });
    api.WorkspaceEdit = RecordingEdit;
    await load(api).activate(context());
    const text = 'class ATest {\n  void t(Calc c) {\n    int x = c.state;\n  }\n}\n';
    const document = {
      ...fakeDocument('file:///ATest.java', text),
      offsetAt: (p) => text.split('\n').slice(0, p.line).join('\n').length + 1 + p.character,
    };
    // How the Java extension reports the problem id, with a link to its description.
    const access = { code: { value: '33554503', target: 'https://example.org' }, range: range(2, 14, 2, 19) };

    const [action] = await handlers.codeActions.provideCodeActions(
      document, range(2, 14, 2, 14), { diagnostics: [access] });

    assert.strictEqual(action.kind, 'quickfix');
    assert.strictEqual(action.isPreferred, true);
    assert.deepStrictEqual(action.diagnostics, [access]);
    assert.deepStrictEqual(action.edit.entries, [{
      uri: 'file:///Calc.java',
      range: { start: { line: 3, character: 2 }, end: { line: 3, character: 2 } },
      text: '@GlassBox ',
    }]);
  }),
);

test(
  'a VS Code without snippet edits gets the plain text of the attributes fix',
  withHome(async () => {
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, uri, start, length, kind) =>
        cmd === 'glassbox.fixes' && kind === 'attributes'
          ? [{
            title: 'Add missing GlassBox attributes',
            changes: [{
              uri: 'file:///A.java',
              range: range(0, 19, 0, 19),
              newText: '(value = "")',
              snippet: '(value = "$1")',
            }],
          }]
          : undefined,
    });
    api.WorkspaceEdit = RecordingEdit; // and no SnippetTextEdit
    await load(api).activate(context());
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => 'class A { @GlassBox int x; }',
      offsetAt: (position) => position.character,
    };
    const attributes = {
      range: range(0, 10, 0, 19),
      message: '[GB0110] accept = [OVERRIDE] requires a reason in @GlassBox("...")',
    };
    const withoutMessage = { range: range(0, 10, 0, 19) };

    const [action] = await handlers.codeActions.provideCodeActions(
      document, range(0, 12, 0, 12), { diagnostics: [withoutMessage, attributes] });

    assert.strictEqual(action.title, 'Add missing GlassBox attributes');
    assert.deepStrictEqual(action.diagnostics, [attributes]);
    assert.deepStrictEqual(action.edit.entries.map((e) => e.text), ['(value = "")']);
  }),
);

test(
  'annotation completion offers nothing when the language server fails or has no answer',
  withHome(async () => {
    const answers = [
      () => { throw new Error('not ready'); },
      () => null,
      () => ({ items: [{ label: '1.3.0', text: '1.3.0' }] }),
      () => ({ start: { line: 0, character: 28 } }),
    ];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd) =>
        cmd === 'glassbox.annotationCompletions' ? answers.shift()() : undefined,
    });
    await load(api).activate(context());
    const provider = handlers.completions[handlers.completions.length - 1];
    const document = {
      uri: { toString: () => 'file:///A.java' },
      getText: () => 'class A { @GlassBox(until = "1.") int x; }',
      offsetAt: (position) => position.character,
    };
    const position = { line: 0, character: 32 };

    for (const what of ['failure', 'no answer', 'no start', 'no items']) {
      assert.deepStrictEqual(await provider.provideCompletionItems(document, position), [], what);
    }
    assert.strictEqual(answers.length, 0);
  }),
);

test(
  'GlassBox: Find reflection usages treats no answer as none found',
  withHome(async () => {
    const { api, state, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async () => undefined,
    });
    await load(api).activate(context());

    await handlers['glassbox.findReflectionUsages']();

    assert.strictEqual(state.diagnostics.size, 0);
    assert.strictEqual(
      state.messages.at(-1).message,
      'GlassBox: no reflection in test code that GlassBox can replace.');
  }),
);

function usageAt(uri, line) {
  return { uri, range: range(line, 0, line, 10), message: USAGE };
}

/** The reflection usages in a collection of their own, apart from the declaration problems. */
function reflectionCollection(api) {
  const usages = new Map();
  const create = api.languages.createDiagnosticCollection;
  api.languages.createDiagnosticCollection = (name) => (name === 'glassbox-reflection'
    ? {
      set: (uri, diagnostics) => usages.set(uri.toString(), diagnostics),
      delete: (uri) => usages.delete(uri.toString()),
      has: (uri) => usages.has(uri.toString()),
      clear: () => usages.clear(),
      dispose() {},
    }
    : create(name));
  return usages;
}

test(
  'a changed document with listed reflection usages gets the new ones, keeps them on a failure, loses them on no answer',
  withHome(async () => {
    const refreshes = [
      async () => [{ uri: 'file:///ATest.java', range: range(9, 4, 9, 30), message: USAGE }],
      async () => { throw new Error('not ready'); },
      async () => undefined,
    ];
    const { api, handlers } = fakeVscode({
      global: '-javaagent:already/there/glassbox-jdt.jar',
      executeCommand: async (command, cmd, ...args) => {
        if (cmd !== 'glassbox.reflectionUsages') return undefined;
        return args.length === 0
          ? [{ uri: 'file:///ATest.java', range: range(4, 4, 4, 30), message: USAGE }]
          : refreshes.shift()();
      },
    });
    const usages = reflectionCollection(api);
    await load(api).activate(context());
    await handlers['glassbox.findReflectionUsages']();
    const document = fakeDocument('file:///ATest.java', 'class ATest {}');
    const lines = () => usages.get('file:///ATest.java').map((d) => d.range.start.line);

    handlers.change({ document });
    await delay(600);
    assert.deepStrictEqual(lines(), [9]);

    handlers.change({ document });
    await delay(600);
    assert.deepStrictEqual(lines(), [9]);

    handlers.change({ document });
    await delay(600);
    assert.strictEqual(usages.has('file:///ATest.java'), false);
    assert.strictEqual(refreshes.length, 0);
  }),
);

test(
  'the enable command after "Not Now" on the move: the language server gets the new agent',
  withHome(async (home) => {
    const old = '-javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar';
    const { api, state, handlers } = fakeVscode({
      answers: ['Not Now', 'Add', 'Move', 'Reload Window'],
      global: '-Xmx4G',
      workspace: `-Xmx2G ${old}`,
    });
    await load(api).activate(context());
    await delay(0);
    await handlers['glassbox.enable']();

    // The workspace value with the old agent replaces the user value: the move is offered, and after
    // the reload jdt.ls starts with the current agent, not the one of another machine.
    assert.strictEqual(state.messages[2].message, OVERRIDE_QUESTION);
    assert.strictEqual(state.workspace, undefined);
    assert.strictEqual(state.effective(), `-Xmx4G -Xmx2G -javaagent:${stablePath(home)}`);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'the enable command with an old agent in the workspace settings: declining the move warns that GlassBox is not active',
  withHome(async () => {
    const workspace = '-javaagent:/old/home/.glassbox/agents/glassbox-jdt-0.0.0-stale.jar';
    const { api, state, handlers } = fakeVscode({ answers: ['Not Now', 'Add', 'Not Now'], workspace });
    await load(api).activate(context());
    await delay(0);
    await handlers['glassbox.enable']();

    assert.strictEqual(state.workspace, workspace);
    assert.strictEqual(state.reloads, 0);
    assert.ok(state.warnings[0].startsWith('GlassBox is not active in this workspace'), state.warnings[0]);
  }),
);

test(
  'the enable command with the current agent in the workspace settings offers the reload only',
  withHome(async (home) => {
    const workspace = `-javaagent:${stablePath(home)}`;
    const { api, state, handlers } = fakeVscode({ answers: ['Not Now', 'Add', 'Reload Window'], workspace });
    await load(api).activate(context());
    await delay(0);
    await handlers['glassbox.enable']();

    assert.ok(state.messages[2].message.includes('Reload the window'), state.messages[2].message);
    assert.strictEqual(state.effective(), workspace);
    assert.strictEqual(state.reloads, 1);
  }),
);

test(
  'a slow answer for an older edit does not bring back a reflection usage a newer edit removed',
  withHome(async () => {
    const uri = 'file:///CalcTest.java';
    const usage = { uri, range: range(1, 0, 1, 10), message: USAGE };
    let calls = 0;
    const { api, handlers } = fakeVscode({
      executeCommand: async (command, id, ...args) => {
        if (id !== 'glassbox.reflectionUsages') return undefined;
        if (args.length === 0) return [usage]; // the search over the workspace
        calls++;
        if (calls === 1) {
          await delay(800); // the server is slow on the first edit, which still has the usage
          return [usage];
        }
        return []; // the second edit removed it
      },
    });
    const usages = reflectionCollection(api);
    await load(api).activate(context());
    await handlers['glassbox.findReflectionUsages']();
    assert.strictEqual(usages.get(uri).length, 1);

    const document = fakeDocument(uri, 'class CalcTest {}');
    handlers.change({ document });
    await delay(550); // first refresh is asked, answer pending
    handlers.change({ document });
    await delay(550); // second refresh answers [] and clears the file
    await delay(400); // the first answer arrives late

    assert.strictEqual(calls, 2);
    assert.strictEqual(usages.has(uri), false);
  }),
);

test(
  'a slow answer for an edit does not overwrite the result of a search that came after it',
  withHome(async () => {
    const uri = 'file:///CalcTest.java';
    const searches = [[usageAt(uri, 1)], [usageAt(uri, 7)]];
    const { api, handlers } = fakeVscode({
      executeCommand: async (command, id, ...args) => {
        if (id !== 'glassbox.reflectionUsages') return undefined;
        if (args.length === 0) return searches.shift();
        await delay(300); // the edit's answer, for the text before the search
        return [usageAt(uri, 3)];
      },
    });
    const usages = reflectionCollection(api);
    await load(api).activate(context());
    await handlers['glassbox.findReflectionUsages']();

    handlers.change({ document: fakeDocument(uri, 'class CalcTest {}') });
    await delay(550); // the refresh is asked, its answer pending
    await handlers['glassbox.findReflectionUsages']();
    await delay(300); // the refresh answers after the search

    assert.deepStrictEqual(usages.get(uri).map((d) => d.range.start.line), [7]);
  }),
);

test(
  'the override move keeps a JVM that starts: a workspace collector replaces the default one',
  withHome(async (home) => {
    // The default of java.jdt.ls.vmargs of the Red Hat Java extension.
    const defaultValue = '-XX:+UseParallelGC -XX:GCTimeRatio=4 -XX:AdaptiveSizePolicyWeight=90'
      + ' -Dsun.zip.disableMemoryMapping=true -Xmx2G -Xms100m -Xlog:disable';
    const { api, state } = fakeVscode({
      answers: ['Add', 'Move', 'Reload Window'],
      defaultValue,
      workspace: '-XX:+UseG1GC -Xmx4G',
    });
    await load(api).activate(context());
    await delay(0);

    // Before the move this workspace ran jdt.ls with G1 alone; the JVM refuses two collectors
    // ("Multiple garbage collectors selected") and jdt.ls would not start in any workspace.
    assert.strictEqual(
      state.effective(),
      '-XX:GCTimeRatio=4 -XX:AdaptiveSizePolicyWeight=90 -Dsun.zip.disableMemoryMapping=true'
        + ` -Xmx2G -Xms100m -Xlog:disable -XX:+UseG1GC -Xmx4G -javaagent:${stablePath(home)}`);
  }),
);

test(
  'the override move of a workspace and a folder value selects the collector of the folder alone',
  withHome(async (home) => {
    const { api, state } = fakeVscode({
      answers: ['Move', 'Reload Window'],
      global: `-XX:+UseParallelGC -javaagent:${stablePath(home)}`,
      workspace: '-XX:+UseG1GC -Xmx2G',
      folder: '-XX:+UseZGC',
    });
    await load(api).activate(context());
    await delay(0);

    const collectors = state.effective().split(' ').filter((a) => /^-XX:\+Use\w*GC$/.test(a));
    assert.deepStrictEqual(collectors, ['-XX:+UseZGC'], state.effective());
  }),
);
