'use strict';

// The oldest VS Code the extension declares must have every API the extension relies on.
const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const manifest = require('../package.json');

test('engines.vscode admits no VS Code without SnippetTextEdit.keepWhitespace (1.98)', () => {
  const source = fs.readFileSync(path.join(__dirname, '..', 'extension.js'), 'utf8');
  assert.ok(source.includes('snippet.keepWhitespace = true'));
  const [major, minor] = /\^?(\d+)\.(\d+)/.exec(manifest.engines.vscode).slice(1).map(Number);
  assert.ok(major > 1 || minor >= 98, `engines.vscode is ${manifest.engines.vscode}`);
});
