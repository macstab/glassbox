'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fixes = require('../fixes');
const { requests, commandArguments, apply, offsetAt, lensTitle } = fixes;

test('asks about the not visible problems only', () => {
  const diagnostics = [
    { code: '33554503', start: 10, end: 15 },
    { code: '16777235', start: 20, end: 25 },
    { code: { value: '67108965' }, start: 30, end: 35 },
  ];
  assert.deepStrictEqual(requests(diagnostics, 12, 'return calc.state;'), [
    { kind: 'access', start: 10, length: 5 },
    { kind: 'access', start: 30, length: 5 },
  ]);
});

test('asks about declarations that lack attributes their conflicts or the policy require', () => {
  const diagnostics = [
    { message: '[GB0110] accept = [OVERRIDE] requires a reason', start: 10, end: 40 },
    { message: "[GB0113] the project's GlassBox policy requires a version in until", start: 50, end: 60 },
    // One fix adds every missing attribute of a declaration: one request per annotation.
    { message: "[GB0112] the project's GlassBox policy requires a reason in value", start: 50, end: 60 },
    { message: '[GB0102] already public', start: 70, end: 80 },
  ];
  assert.deepStrictEqual(requests(diagnostics, 12, 'int x;'), [
    { kind: 'attributes', start: 10, length: 30 },
    { kind: 'attributes', start: 50, length: 10 },
  ]);
});

test('asks about a declaration that lacks only the attribute the policy requires', () => {
  const diagnostics = [
    { message: "[GB0113] the project's GlassBox policy requires a version in until", start: 50, end: 60 },
  ];
  assert.deepStrictEqual(requests(diagnostics, 12, 'int x;'), [
    { kind: 'attributes', start: 50, length: 10 },
  ]);
});

test('offers the optional audit in the header of an element that @GlassBox opens', () => {
  const audit = (text) => fixes.auditRequest(text.replace('|', ''), text.indexOf('|'));
  const request = (text) => ({ kind: 'audit', start: text.indexOf('|'), length: 0 });
  for (const text of [
    '@GlassBox("why") private int |state;',
    '@GlassBox("why") private int state|;',
    '@com.macstab.glassbox.GlassBox("why") int st|ate;',
    '@Glass|Box("why") int state;',
    '@GlassBox(accept = {GlassBox.OVERRIDE}, value = "x"|) private void step() { }',
    '@GlassBox("why")\nprivate void st|ep() { }',
    '@GlassBox("why") @Other(a = {1}) int |state;',
    '@GlassBox("a ; { b") int |state;',
    '@GlassBox("why") class Calc extends |Base {',
    // The audit of the neighbour element is no audit of this one.
    '@GlassBoxAudit(risk = 1) @GlassBox("a") int a;\n@GlassBox("b") int |b;',
    '@GlassBox("a") @GlassBoxAudit(risk = 1) int a;\n@GlassBox("b") int |b;',
    '@GlassBoxAudit(risk = 1)\n@GlassBox("a") int a;\n@GlassBox("b")\nint |b;',
  ]) {
    assert.deepStrictEqual(audit(text), request(text), text);
  }
  for (const text of [
    // The body of the element, and what comes after it.
    '@GlassBox("why") void step() {\n  int |x;',
    '@GlassBox("why") int state; int |other;',
    '@GlassBox("why") class Calc {\n  int |x;',
    // @GlassBoxFor and @GlassBoxAudit are not the opening of a member of the main code.
    '@GlassBoxFor(methods = "reset") Client |client;',
    '@GlassBoxAudit(risk = 1) int |state;',
    '@GlassBoxAudit(risk = 1) @GlassBox("why") int |state;',
    '@GlassBox("why") @GlassBoxAudit(risk = 1) int |state;',
    'private int |state;',
  ]) {
    assert.strictEqual(audit(text), null, text);
  }
  // The audit is no part of the requests made on every code-action request.
  assert.deepStrictEqual(requests([], 20, '@GlassBox("why") private int state;'), []);
});

test('asks for annotation completion only inside the open arguments of a GlassBox annotation', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(accept = |'));
  assert.ok(inside('@GlassBox(value = "a (b", until = "|'));
  assert.ok(inside('@GlassBoxFor(methods = "reset", accept = |'));
  assert.ok(inside('@GlassBoxAudit(risk = GlassBoxAudit.|'));
  assert.ok(inside('@com.macstab.glassbox.GlassBox(accept = |'));
  assert.ok(!inside('@GlassBox("why") int |'));
  assert.ok(!inside('int x = foo(|'));
  assert.ok(!inside('@Other(accept = |'));
});

test('a string ending in an escaped backslash is closed, an escaped quote is not', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(value = "C:\\\\", |'));
  assert.ok(!inside('@GlassBox(value = "C:\\\\") int |'));
  assert.ok(inside('@GlassBox(value = "a\\" ) |'));
});

test('a text block with a lone quote stays one string', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(value = """\n  say " hi ) \n  """, |'));
  assert.ok(!inside('@GlassBox(value = """\n  say " hi\n  """) int |'));
  assert.ok(inside('@GlassBox(value = """\n  open " |'));
});

test('asks about reflection in documents that may hold it', () => {
  assert.deepStrictEqual(requests([], 7, 'Field f = Calc.class.getDeclaredField("state");'), [
    { kind: 'reflection', start: 7, length: 0 },
  ]);
  assert.deepStrictEqual(requests([], 7, 'ReflectionTestUtils.setField(calc, "state", 3);'), [
    { kind: 'reflection', start: 7, length: 0 },
  ]);
  assert.deepStrictEqual(
    requests([], 7, 'Field f = C.class.getDeclaredField("s");\nreturn f.getInt(c);'),
    [{ kind: 'reflection', start: 7, length: 0 }]);
  assert.deepStrictEqual(requests([], 7, 'int x = calc.state();'), []);
});

test('asks about reflection the three-line window shows only by method name', () => {
  // The import that names the library is far from the cursor: the call alone must trigger it.
  const ask = (text) => requests([], 3, text);
  assert.strictEqual(ask('field.setAccessible(true);').length, 1);
  assert.strictEqual(ask('invokeMethod(calc, "reset");').length, 1);
  assert.strictEqual(ask('setInternalState(calc, "state", 3);').length, 1);
  assert.strictEqual(ask('int s = getInternalState(calc, "state");').length, 1);
});

test('asks about the shapes the language server recognizes, constructors and forName too', () => {
  const ask = (text) => requests([], 3, text);
  assert.strictEqual(ask('ConstructorUtils.invokeConstructor(Calc.class, 1);').length, 1);
  assert.strictEqual(ask('Class<?> c = Class.forName("acme.Calc");').length, 1);
  assert.strictEqual(ask('c.getConstructor(int.class);').length, 1);
  assert.strictEqual(ask('c.getMethod("state");').length, 1);
});

test('asks about the reflection "Find reflection usages" listed, at its start', () => {
  // A statically imported setField: nothing near the cursor names reflection, the diagnostic does.
  assert.deepStrictEqual(
    requests([{ code: fixes.REFLECTION_USAGE, start: 4, end: 30 }], 12, 'setField(calc, "state", 3);'),
    [{ kind: 'reflection', start: 4, length: 0 }]);
  assert.deepStrictEqual(
    requests([{ code: fixes.REFLECTION_USAGE, start: 4, end: 30 }], 12, 'ReflectionTestUtils.setField(c, "s", 3);'),
    [{ kind: 'reflection', start: 4, length: 0 }]);
});

test('passes the URI, the place and the kind', () => {
  assert.deepStrictEqual(
    commandArguments('file:///a/B.java', { kind: 'access', start: 3, length: 4 }),
    ['file:///a/B.java', 3, 4, 'access']);
});

test('applies the changes of a fix to several files', () => {
  const texts = {
    'file:///Calc.java': 'class Calc {\n  private int state;\n}\n',
    'file:///CalcTest.java': 'a\r\nb\r\n',
  };
  const fix = {
    title: 'Open',
    changes: [
      { uri: 'file:///Calc.java', range: range(1, 2, 1, 2), newText: '@GlassBox ' },
      { uri: 'file:///Calc.java', range: range(0, 0, 0, 0), newText: 'import x.GlassBox;\n' },
      { uri: 'file:///CalcTest.java', range: range(1, 0, 1, 1), newText: 'c' },
    ],
  };
  assert.deepStrictEqual(apply(texts, fix), {
    'file:///Calc.java': 'import x.GlassBox;\nclass Calc {\n  @GlassBox private int state;\n}\n',
    'file:///CalcTest.java': 'a\r\nc\r\n',
  });
});

test('positions count line ends like the language server', () => {
  assert.strictEqual(offsetAt('a\r\nb\rc', { line: 2, character: 0 }), 5);
  assert.strictEqual(offsetAt('ab', { line: 0, character: 1 }), 1);
});

function range(l1, c1, l2, c2) {
  return { start: { line: l1, character: c1 }, end: { line: l2, character: c2 } };
}

test('the lens names the uses in tests', () => {
  assert.strictEqual(lensTitle('Opened for tests by @GlassBox', 1),
    'Opened for tests by @GlassBox · 1 use in tests');
  assert.strictEqual(lensTitle('Opened for tests by @GlassBox: why', 3),
    'Opened for tests by @GlassBox: why · 3 uses in tests');
});

test('a member completion starts after the dot before the cursor', () => {
  assert.strictEqual(fixes.dotBefore('return calc.', 12), 11);
  assert.strictEqual(fixes.dotBefore('return calc.st', 14), 11);
  assert.strictEqual(fixes.dotBefore('return calc', 11), -1);
  assert.strictEqual(fixes.dotBefore('a.b(x).$val', 11), 6);
});

test('a member GlassBox can open says what choosing it does', () => {
  assert.deepStrictEqual(
    fixes.completion({ name: 'state', method: false, parameters: '', type: 'int', how: '@GlassBox' }),
    { label: 'state', detail: '', description: 'int  (not opened: choosing it opens it with @GlassBox)', insertText: 'state' });
  assert.strictEqual(
    fixes.completion({ name: 'twice', method: true, parameters: '(int)', type: 'int', how: '@GlassBox' }).insertText,
    'twice($0)');
  assert.strictEqual(
    fixes.completion({ name: 'reset', method: true, parameters: '()', type: 'void', how: '@GlassBoxFor' }).insertText,
    'reset()');
});

test('a member name with snippet syntax is escaped in the inserted text, not the label', () => {
  const field = fixes.completion({ name: 'a$b', method: false, parameters: '', type: 'int', how: '@GlassBox' });
  assert.strictEqual(field.label, 'a$b');
  assert.strictEqual(field.insertText, 'a\\$b');
  const method = fixes.completion({ name: 'c}d', method: true, parameters: '(int)', type: 'int', how: '@GlassBox' });
  assert.strictEqual(method.label, 'c}d');
  assert.strictEqual(method.insertText, 'c\\}d($0)');
});

test('reflection markers far from the cursor do not trigger a request', () => {
  const nearLines = ['a', 'b', 'c', 'Field f = Calc.class.getDeclaredField("x");', 'cursor', 'e', 'f'];
  const near = nearLines.join('\n');
  const cursor = nearLines.slice(0, 4).join('\n').length + 1; // the start of the "cursor" line
  assert.deepStrictEqual(requests([], cursor, near), [{ kind: 'reflection', start: cursor, length: 0 }]);

  const farLines = ['Field f = Calc.class.getDeclaredField("x");', 'a', 'b', 'c', 'cursor', 'e', 'f', 'g'];
  const far = farLines.join('\n');
  const cursorFar = farLines.slice(0, 4).join('\n').length + 1; // the start of the "cursor" line
  assert.deepStrictEqual(requests([], cursorFar, far), []);
});

test('parentheses inside the arguments of a GlassBox annotation do not close them', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(value = reason(1), accept = |'));
  assert.ok(!inside('@GlassBox(value = reason(1)) int |'));
});

test('a string left open at the end of its line ends there, not at a quote of a later line', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(value = "open\n    , accept = |'));
  assert.ok(!inside('@GlassBox(value = "open\n) int |'));
});

test('a comment in the header does not end it: the audit is still offered', () => {
  const audit = (text) => fixes.auditRequest(text.replace('|', ''), text.indexOf('|'));
  for (const text of [
    '@GlassBox("why") // see {@link Calc#reset}\nprivate int |state;',
    '@GlassBox("why") // legacy; remove in 3.0\nprivate int |state;',
    '@GlassBox("why") /* {@code x} */ private int |state;',
    // The cursor in a comment that is still open there.
    '@GlassBox("why") // legacy; |',
    '@GlassBox("why") // legacy; |\nprivate int state;',
    '@GlassBox("why") /* legacy; |',
    '@GlassBox("why") /* legacy; | */ private int state;',
  ]) {
    assert.deepStrictEqual(audit(text), { kind: 'audit', start: text.indexOf('|'), length: 0 }, text);
  }
});

test('comments and char literals inside the arguments of a GlassBox annotation do not close them', () => {
  const inside = (text) => fixes.inGlassBoxArguments(text.replace('|', ''), text.indexOf('|'));
  assert.ok(inside('@GlassBox(value = "x" /* ) */, accept = |'));
  assert.ok(inside('@GlassBox(value = "x" // )\n    , accept = |'));
  assert.ok(inside("@GlassBox(value = \"x\", separator = ')', accept = |"));
  assert.ok(inside("@GlassBox(value = '|"));
  assert.ok(!inside('@GlassBox(value = "x" /* ) */) int |'));
});

test('a string or char literal still open at the cursor does not end the header', () => {
  const audit = (text) => fixes.auditRequest(text.replace('|', ''), text.indexOf('|'));
  for (const text of ['@GlassBox("why") @Tag("a; |', `@GlassBox("why") @Tag(';|`]) {
    assert.deepStrictEqual(audit(text), { kind: 'audit', start: text.indexOf('|'), length: 0 }, text);
  }
});

test('the audit is offered in the whole header of an element with a multi-line or stacked @GlassBox', () => {
  const audit = (text) => fixes.auditRequest(text.replace('|', ''), text.indexOf('|'));
  for (const text of [
    [
      '  int before;',
      '  @GlassBox(',
      '      value = "discount rules are tested in isolation",',
      '      accept = GlassBox.FRAMEWORK,',
      '      until = "2.0.0")',
      '  private BigDecimal |applyDiscount(BigDecimal price) {',
    ].join('\n'),
    [
      '  }',
      '  @GlassBox("why")',
      '  @Deprecated',
      '  @SuppressWarnings({"unchecked", "rawtypes"})',
      '  @Override',
      '  @Nullable',
      '  public Object |apply(Object value) {',
    ].join('\n'),
  ]) {
    assert.deepStrictEqual(audit(text), { kind: 'audit', start: text.indexOf('|'), length: 0 }, text);
  }
  // An audit anywhere in that header is the element's own.
  const audited = '@GlassBox(\n  value = "why",\n  until = "2.0.0")\n@GlassBoxAudit(risk = 1)\n'
    + '@Deprecated\n@Override\nint |state;';
  assert.strictEqual(audit(audited), null);
});

test('the header is looked for a bounded number of characters back', () => {
  const audit = (text) => fixes.auditRequest(text.replace('|', ''), text.indexOf('|'));
  const filler = `/* ${'x'.repeat(4000)} */\n`;
  assert.strictEqual(audit(`@GlassBox("why")\n${filler}int |state;`), null);
  // A window that starts inside parentheses still sees the end of the header after them.
  const call = `int old = compute(${'1 + '.repeat(1000)}1);\n`;
  assert.strictEqual(audit(`${call}@GlassBox("a") int a;\nint |b;`), null);
  assert.deepStrictEqual(
    audit(`${call}@GlassBox("why") int |state;`),
    { kind: 'audit', start: `${call}@GlassBox("why") int |state;`.indexOf('|'), length: 0 });
});
