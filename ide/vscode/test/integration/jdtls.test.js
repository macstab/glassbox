// The code actions with the real Java language server: the jdt.ls of the Red Hat Java extension
// with the GlassBox agent and the GlassBox bundle, on an Eclipse project with main and test
// sources and a library. Needs the environment of the Gradle task :glassbox-jdtls:jdtlsIntegrationTest.
'use strict';

const test = require('node:test');
const assert = require('node:assert');
const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { pathToFileURL } = require('url');
const { Client } = require('./lsp');
const fixes = require('../../fixes');
const testClasspath = require('../../testclasspath');

const env = process.env;
const ready = env.GLASSBOX_JDTLS_HOME && env.GLASSBOX_AGENT && env.GLASSBOX_BUNDLE;

test('the GlassBox code actions in the Java language server', { skip: !ready, timeout: 120000 }, async () => {
  // The real path: the server reports /private/var/..., not the /var/... link of macOS.
  const dir = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'glassbox-jdtls-')));
  const project = path.join(dir, 'demo');
  const files = {
    'src/main/java/com/acme/Calc.java':
      'package com.acme;\n\npublic class Calc {\n  private int state;\n\n  public int state() {\n    return state;\n  }\n}\n',
    'src/test/java/com/acme/other/CalcTest.java':
      'package com.acme.other;\n\nimport com.acme.Calc;\n\nclass CalcTest {\n  int read(Calc calc) {\n    return calc.state;\n  }\n}\n',
    'src/test/java/com/acme/ClientTest.java':
      'package com.acme;\n\nimport com.acme.sdk.Client;\n\nclass ClientTest {\n  Client client = new Client();\n\n  void use() {\n    client.reset();\n  }\n}\n',
    'src/test/java/com/acme/OpenedTest.java':
      'package com.acme;\n\nclass OpenedTest {\n  @com.macstab.glassbox.GlassBox("why") int opened;\n}\n',
    'src/test/java/com/acme/ReflectionTest.java':
      'package com.acme;\n\nimport java.lang.reflect.Field;\n\nclass ReflectionTest {\n  int read(Calc calc) throws Exception {\n    Field field = Calc.class.getDeclaredField("state");\n    field.setAccessible(true);\n    return field.getInt(calc);\n  }\n}\n',
  };
  writeProject(project, files, env.GLASSBOX_LIBRARIES.split(path.delimiter));
  const uri = (file) => pathToFileURL(path.join(project, file)).toString();
  const texts = Object.fromEntries(Object.entries(files).map(([f, t]) => [uri(f), t]));

  const server = start(dir);
  const diagnostics = new Map();
  server.on((m) => {
    if (m.method === 'textDocument/publishDiagnostics') diagnostics.set(m.params.uri, m.params.diagnostics);
  });
  try {
    const started = server.waitFor(
      (m) => m.method === 'language/status' && ['ServiceReady', 'Started'].includes(m.params.type),
      'the server');
    await server.request('initialize', {
      processId: process.pid,
      rootUri: pathToFileURL(dir).toString(),
      workspaceFolders: [{ uri: pathToFileURL(dir).toString(), name: 'it' }],
      capabilities: {
        workspace: { workspaceEdit: { documentChanges: true }, executeCommand: {} },
        textDocument: { codeAction: {}, publishDiagnostics: {} },
      },
      initializationOptions: {
        bundles: [env.GLASSBOX_BUNDLE],
        // No automatic build: one that runs while the tests are open hands their new markers to the
        // server's delayed revalidation of the open buffer, which under load sometimes never runs,
        // and a close does not publish the markers again, so the clean state never arrived. Every
        // build here is requested and runs on closed files, whose markers are published.
        settings: { java: { autobuild: { enabled: false } } },
        extendedClientCapabilities: { classFileContentsSupport: false },
      },
    });
    server.notify('initialized', {});
    await started;
    for (const file of Object.keys(files).filter((f) => f.includes('/test/'))) {
      server.notify('textDocument/didOpen', {
        textDocument: { uri: uri(file), languageId: 'java', version: 1, text: files[file] },
      });
    }
    await server.request('java/buildWorkspace', true);

    const calcTest = uri('src/test/java/com/acme/other/CalcTest.java');
    const clientTest = uri('src/test/java/com/acme/ClientTest.java');
    const reflectionTest = uri('src/test/java/com/acme/ReflectionTest.java');
    await until(() => codes(diagnostics, calcTest).includes('33554503'), 'the access error in CalcTest');
    await until(() => codes(diagnostics, clientTest).includes('67108965'), 'the access error in ClientTest');

    // Completion after "calc.": the member GlassBox can open, not opened yet.
    const calcText = texts[calcTest];
    const members = await server.request('workspace/executeCommand', {
      command: fixes.COMPLETIONS,
      arguments: [calcTest, calcText.indexOf('calc.state') + 'calc'.length],
    });
    assert.deepStrictEqual(members.map((m) => `${m.name} ${m.how}`), ['state @GlassBox']);

    // Quick fix on main code: @GlassBox on the field.
    let fix = await accessFix(server, diagnostics, texts, calcTest, '33554503');
    assert.strictEqual(fix.title, "Open 'Calc.state' for tests with @GlassBox");
    apply(server, project, texts, fix);
    const calc = texts[uri('src/main/java/com/acme/Calc.java')];
    assert.match(calc, /import com\.macstab\.glassbox\.GlassBox;/);
    assert.match(calc, /@GlassBox\(""\) private int state;/);

    // Optional @GlassBoxAudit on the element just opened: offered in its header, never applied on its
    // own; its ticket is the first stop of the snippet.
    const mainFile = uri('src/main/java/com/acme/Calc.java');
    const audit = await command(server, mainFile, {
      kind: 'audit', start: calc.indexOf('private int state'), length: 0 });
    assert.strictEqual(audit.length, 1);
    assert.strictEqual(audit[0].title, 'Add @GlassBoxAudit');
    assert.match(audit[0].changes[0].newText, /@GlassBoxAudit\(risk = GlassBoxAudit\.LOW, ticket = ""\)/);
    assert.match(audit[0].changes[0].snippet, /ticket = "\$1"/);
    assert.deepStrictEqual(
      await command(server, mainFile, { kind: 'audit', start: calc.indexOf('return state'), length: 0 }),
      [], 'no audit inside the body');

    // The audit is for main code only, as in the other IDEs: not on an element opened in test code.
    const openedTest = uri('src/test/java/com/acme/OpenedTest.java');
    assert.deepStrictEqual(
      await command(server, openedTest, {
        kind: 'audit', start: texts[openedTest].indexOf('int opened'), length: 0 }),
      [], 'no audit in test code');

    // Quick fix on a library: @GlassBoxFor.
    fix = await accessFix(server, diagnostics, texts, clientTest, '67108965');
    assert.strictEqual(fix.title, "Open 'Client.reset()' for this test class with @GlassBoxFor");
    apply(server, project, texts, fix);
    assert.match(texts[clientTest], /@GlassBoxFor\(methods = "reset", reason = ""\) Client client/);

    // GlassBox: Find reflection usages, over the workspace: the lookup in ReflectionTest, nothing else.
    const found = await server.request('workspace/executeCommand', {
      command: fixes.REFLECTION_USAGES,
      arguments: [],
    });
    assert.deepStrictEqual(
      found.map((u) => [u.uri, u.range.start.line, u.range.start.character, u.message]),
      [[reflectionTest, 6, 18,
        "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler checks"]]);

    // Rewrite of reflection.
    const text = texts[reflectionTest];
    const offset = text.indexOf('getInt');
    const [request] = fixes.requests([], offset, text);
    const answer = await command(server, reflectionTest, request);
    assert.strictEqual(answer.length, 1);
    apply(server, project, texts, answer[0]);
    assert.match(texts[reflectionTest], /return calc\.state;/);
    assert.doesNotMatch(texts[reflectionTest], /getDeclaredField/);
    // Refreshed for the one document after the fix: nothing left there.
    assert.deepStrictEqual(await server.request('workspace/executeCommand', {
      command: fixes.REFLECTION_USAGES,
      arguments: [reflectionTest],
    }), []);

    // Completion offers the opened field in test code, as for any visible member.
    const completionFile = uri('src/test/java/com/acme/other/CompletionTest.java');
    const completionText =
      'package com.acme.other;\n\nclass CompletionTest {\n  int read(com.acme.Calc calc) {\n    return calc.sta\n  }\n}\n';
    fs.writeFileSync(new URL(completionFile), completionText);
    server.notify('textDocument/didOpen', {
      textDocument: { uri: completionFile, languageId: 'java', version: 1, text: completionText },
    });
    const completion = await server.request('textDocument/completion', {
      textDocument: { uri: completionFile },
      position: { line: 4, character: 19 },
    });
    const labels = (Array.isArray(completion) ? completion : completion.items).map((i) => i.label);
    assert.ok(labels.some((l) => l.startsWith('state ') || l === 'state'),
      `completion offers the opened field: ${JSON.stringify(labels)}`);
    server.notify('textDocument/didClose', { textDocument: { uri: completionFile } });

    // Declaration problems arrive as diagnostics while typing.
    const badFile = uri('src/test/java/com/acme/BadTest.java');
    const badText =
      'package com.acme;\n\nimport com.acme.sdk.Client;\nimport com.macstab.glassbox.api.GlassBoxFor;\n\n'
      + 'class BadTest {\n  @GlassBoxFor(reason = "why", methods = "missing") Client client;\n}\n';
    fs.writeFileSync(new URL(badFile), badText);
    server.notify('textDocument/didOpen', {
      textDocument: { uri: badFile, languageId: 'java', version: 1, text: badText },
    });
    // What the extension asks when the document opens or changes (glassbox.declarations).
    const declared = await server.request('workspace/executeCommand', {
      command: fixes.DECLARATIONS,
      arguments: [badFile],
    });
    assert.deepStrictEqual(
      declared.map((d) => [d.severity, d.range.start.line, d.message.slice(0, 59)]),
      [[1, 6, '[GB0203] com.acme.BadTest.client: methods pattern "missing"']]);
    server.notify('textDocument/didClose', { textDocument: { uri: badFile } });

    // Completion inside the arguments of GlassBox's annotations: the versions for until come from the
    // project version the build writes beside its policy, the conflicts for accept from GlassBox itself.
    fs.mkdirSync(path.join(project, 'build', 'glassbox'), { recursive: true });
    fs.writeFileSync(path.join(project, 'build', 'glassbox', 'policy.json'), '{"format": 1}');
    fs.writeFileSync(path.join(project, 'build', 'glassbox', 'project.version'), '1.2.0-SNAPSHOT\n');
    // The policy of a directory is looked up at most every two seconds.
    await new Promise((resolve) => setTimeout(resolve, 2100));
    const probeFile = uri('src/test/java/com/acme/AnnotationProbe.java');
    const probeText =
      'package com.acme;\n\nclass AnnotationProbe {\n  @com.macstab.glassbox.GlassBox(until = "") int a;\n'
      + '  @com.macstab.glassbox.GlassBox(accept = ) int b;\n}\n';
    fs.writeFileSync(new URL(probeFile), probeText);
    server.notify('textDocument/didOpen', {
      textDocument: { uri: probeFile, languageId: 'java', version: 1, text: probeText },
    });
    const untilItems = await server.request('workspace/executeCommand', {
      command: fixes.ANNOTATION_COMPLETIONS,
      arguments: [probeFile, probeText.indexOf('until = "') + 'until = "'.length],
    });
    assert.deepStrictEqual(untilItems.items.map((i) => i.text), ['1.2.0', '1.3.0', '2.0.0']);
    assert.deepStrictEqual(untilItems.start, { line: 3, character: 'until = "'.length + probeText.split('\n')[3].indexOf('until = "') });
    const accepts = await server.request('workspace/executeCommand', {
      command: fixes.ANNOTATION_COMPLETIONS,
      arguments: [probeFile, probeText.indexOf('accept = ') + 'accept = '.length],
    });
    assert.deepStrictEqual(accepts.items.map((i) => i.text), [
      'com.macstab.glassbox.GlassBox.OVERRIDE', 'com.macstab.glassbox.GlassBox.FRAMEWORK']);
    // The file stays: one removed behind the server's back is still in its resource tree until the
    // refresh notices, and an incremental build in that window stops with "source file could not be
    // read" without compiling anything, so the tests below would keep their old errors.
    server.notify('textDocument/didClose', { textDocument: { uri: probeFile } });

    // With the agent the opened members compile. Closed, the files get the diagnostics of the build
    // (markers); open, those of the editor buffer, which the server does not revalidate after a
    // change on disk of another file. Closed first, so the build below publishes its markers.
    for (const file of [calcTest, clientTest, reflectionTest, uri('src/main/java/com/acme/Calc.java')]) {
      server.notify('textDocument/didClose', { textDocument: { uri: file } });
    }
    // Incremental, as after a save in the editor: the tests that use the newly opened member must
    // be recompiled although only the main class changed.
    await server.request('java/buildWorkspace', false);
    // This is the only build since the fixes; it recompiles the tests, so their markers change and
    // are published.
    for (const file of [calcTest, clientTest, reflectionTest]) {
      await until(
        () => errors(diagnostics, file).length === 0,
        `no errors in ${file}: ${JSON.stringify(errors(diagnostics, file))}`);
    }
    // The files had errors before the fixes, so a clean state was published for them.
    assert.ok(diagnostics.has(calcTest) && diagnostics.has(clientTest));

    // The lens over the opened field, once the tests compile: the server finds the field, the
    // references count the test's use.
    const calcUri = uri('src/main/java/com/acme/Calc.java');
    const opened = await server.request('workspace/executeCommand', {
      command: fixes.OPENED,
      arguments: [calcUri],
    });
    assert.deepStrictEqual(opened.map((o) => o.message), ['Opened for tests by @GlassBox']);
    // The uses, resolved separately (glassbox.uses), as the code lens resolves them on demand.
    const uses = await server.request('workspace/executeCommand', {
      command: fixes.USES,
      arguments: [calcUri, opened[0].range.start],
    });
    assert.ok(uses.some((u) => u.uri.endsWith('CalcTest.java')),
      `the lens counts the use in CalcTest: ${JSON.stringify(uses)}`);
    // Find References (Shift+F12) reaches the use in the test too.
    const references = await server.request('textDocument/references', {
      textDocument: { uri: calcUri },
      position: opened[0].range.start,
      context: { includeDeclaration: false },
    });
    assert.ok((references || []).some((r) => r.uri.endsWith('CalcTest.java')),
      `find references reaches CalcTest: ${JSON.stringify(references)}`);

    // A test launch of the Test Runner for Java: the opened classes of the last Gradle build go in
    // front, or the launch starts without them with a warning instead of being refused. A build
    // file makes the folder a project of the build; written after the import, so the server keeps
    // the Eclipse project.
    fs.writeFileSync(path.join(project, 'build.gradle.kts'), '');
    const annotations = env.GLASSBOX_LIBRARIES.split(path.delimiter)
      .find((l) => path.basename(l).startsWith('glassbox-annotation'));
    const output = (dir) => path.join(project, 'bin', dir);
    const launch = (classPaths) => server.request('workspace/executeCommand', {
      command: testClasspath.COMMAND,
      arguments: ['demo', classPaths],
    });
    const testRun = [output('main'), output('test'), annotations];
    const missing = await launch(testRun);
    assert.match(missing.warning, /^GlassBox: the opened classes of .* are missing\./);
    assert.deepStrictEqual(missing.classPaths, testRun);

    const openedDir = path.join(project, 'build', 'glassbox', 'classes', 'main');
    fs.mkdirSync(path.join(openedDir, 'com', 'acme'), { recursive: true });
    const built = new Date(Date.now() + 10000);
    fs.writeFileSync(path.join(openedDir, 'com', 'acme', 'Calc.class'), 'opened');
    fs.utimesSync(path.join(openedDir, 'com', 'acme', 'Calc.class'), built, built);
    // The marker testClasspath reads: not file timestamps, but a fingerprint of the main source
    // roots and the policy that decided what to open.
    const workDir = path.join(project, 'build', 'glassbox');
    const policy = Buffer.from('{}');
    fs.writeFileSync(path.join(workDir, 'policy.json'), policy);
    const sourceFile = path.join(project, 'src/main/java/com/acme/Calc.java');
    writeMarker(workDir, 'build/glassbox/classes/main', policy, sourceFile);
    assert.deepStrictEqual((await launch(testRun)).classPaths, [openedDir, ...testRun]);
    // A main class of main code: no test output on the class path, nothing to open.
    const mainRun = [output('main'), annotations];
    assert.deepStrictEqual((await launch(mainRun)).classPaths, mainRun);

    // Content, not timestamps, decides staleness: the edit, not the touch, makes the copy stale.
    const changed = new Date(Date.now() + 20000);
    fs.appendFileSync(sourceFile, '\n// edited');
    fs.utimesSync(sourceFile, changed, changed);
    const stale = await launch(testRun);
    assert.match(stale.warning, /are older than your code \(src.main.java.com.acme.Calc\.java/);
    assert.deepStrictEqual(stale.classPaths, testRun);

  } catch (e) {
    if (env.GLASSBOX_IT_LOG) fs.writeFileSync(env.GLASSBOX_IT_LOG, server.log.join(''));
    e.message += `\ndiagnostics: ${JSON.stringify([...diagnostics], null, 1).slice(0, 4000)}` +
      `\nserver: ${server.log.join('').slice(-6000)}`;
    throw e;
  } finally {
    await server.stop();
    if (!env.GLASSBOX_IT_KEEP) fs.rmSync(dir, { recursive: true, force: true });
  }
});

function start(dir) {
  const home = env.GLASSBOX_JDTLS_HOME;
  const launcher = fs.readdirSync(path.join(home, 'plugins'))
    .find((n) => /^org\.eclipse\.equinox\.launcher_.*\.jar$/.test(n));
  const platform = process.platform === 'darwin' ? 'config_mac' : process.platform === 'win32' ? 'config_win' : 'config_linux';
  const config = path.join(dir, 'config');
  const arm = process.arch === 'arm64' && process.platform !== 'win32';
  fs.cpSync(path.join(home, arm && fs.existsSync(path.join(home, `${platform}_arm`)) ? `${platform}_arm` : platform), config, { recursive: true });
  const java = env.JAVA_HOME ? path.join(env.JAVA_HOME, 'bin', 'java') : 'java';
  return new Client(java, [
    '-Declipse.application=org.eclipse.jdt.ls.core.id1',
    '-Dosgi.bundles.defaultStartLevel=4',
    '-Declipse.product=org.eclipse.jdt.ls.core.product',
    '-Xmx1G',
    `-javaagent:${env.GLASSBOX_AGENT}`,
    '--add-modules=ALL-SYSTEM',
    '--add-opens', 'java.base/java.util=ALL-UNNAMED',
    '--add-opens', 'java.base/java.lang=ALL-UNNAMED',
    '-jar', path.join(home, 'plugins', launcher),
    '-configuration', config,
    '-data', path.join(dir, 'workspace'),
  ], { cwd: dir });
}

// The marker format testClasspath's OpenedCopies reads: the opened classes' location, then a
// fingerprint over the given main source root, the policy and the project version beside it
// (after a zero byte, if the file is not empty), so it tells the opened copy is fresh by content,
// not by file timestamps.
function writeMarker(workDir, location, policy, sourceFile) {
  const versionFile = path.join(workDir, 'project.version');
  const version = fs.existsSync(versionFile) ? fs.readFileSync(versionFile) : Buffer.alloc(0);
  const digested = version.length === 0 ? policy : Buffer.concat([policy, Buffer.from([0]), version]);
  const policyDigest = crypto.createHash('sha256').update(digested).digest('hex');
  const content = fs.readFileSync(sourceFile);
  const hash = crypto.createHash('sha256').update(content).digest('hex');
  const marker = [
    location,
    'format=4',
    'root=src/main/java',
    `policy=${policyDigest}`,
    `file=src/main/java/com/acme/Calc.java\t${content.length}\t${hash}`,
  ].join('\n') + '\n';
  fs.writeFileSync(path.join(workDir, 'opened-classes.location'), marker);
}

function writeProject(project, files, libraries) {
  for (const [file, text] of Object.entries(files)) {
    fs.mkdirSync(path.dirname(path.join(project, file)), { recursive: true });
    fs.writeFileSync(path.join(project, file), text);
  }
  fs.writeFileSync(path.join(project, '.project'),
    '<?xml version="1.0" encoding="UTF-8"?>\n<projectDescription><name>demo</name><comment></comment><projects></projects>' +
    '<buildSpec><buildCommand><name>org.eclipse.jdt.core.javabuilder</name><arguments></arguments></buildCommand></buildSpec>' +
    '<natures><nature>org.eclipse.jdt.core.javanature</nature></natures></projectDescription>\n');
  const libs = libraries.map((l) => `  <classpathentry kind="lib" path="${l.replace(/\\/g, '/')}"/>\n`).join('');
  fs.writeFileSync(path.join(project, '.classpath'),
    '<?xml version="1.0" encoding="UTF-8"?>\n<classpath>\n' +
    '  <classpathentry kind="src" path="src/main/java" output="bin/main"/>\n' +
    '  <classpathentry kind="src" path="src/test/java" output="bin/test"><attributes><attribute name="test" value="true"/></attributes></classpathentry>\n' +
    '  <classpathentry kind="con" path="org.eclipse.jdt.launching.JRE_CONTAINER"/>\n' + libs +
    '  <classpathentry kind="output" path="bin/default"/>\n</classpath>\n');
  fs.mkdirSync(path.join(project, '.settings'), { recursive: true });
  fs.writeFileSync(path.join(project, '.settings', 'org.eclipse.jdt.core.prefs'),
    'eclipse.preferences.version=1\norg.eclipse.jdt.core.compiler.compliance=21\n' +
    'org.eclipse.jdt.core.compiler.source=21\norg.eclipse.jdt.core.compiler.codegen.targetPlatform=21\n');
}

async function accessFix(server, diagnostics, texts, uri, code) {
  const text = texts[uri];
  const found = (diagnostics.get(uri) || []).filter((d) => String(d.code) === code)
    .map((d) => ({ code: d.code, start: fixes.offsetAt(text, d.range.start), end: fixes.offsetAt(text, d.range.end) }));
  const requests = fixes.requests(found, found[0].start, '');
  assert.strictEqual(requests.length, 1);
  const answer = await command(server, uri, requests[0]);
  assert.ok(answer.length >= 1, `a fix for ${uri}`);
  return answer[0];
}

function command(server, uri, request) {
  return server.request('workspace/executeCommand', {
    command: fixes.COMMAND,
    arguments: fixes.commandArguments(uri, request),
  });
}

// Applies a fix as VS Code does: open documents change in the editor, others on disk.
const versions = new Map();
function apply(server, project, texts, fix) {
  const next = fixes.apply(texts, fix);
  for (const uri of new Set(fix.changes.map((c) => c.uri))) {
    texts[uri] = next[uri];
    const file = new URL(uri);
    fs.writeFileSync(file, next[uri]);
    // As the editor does: a file the fix changes is opened if needed, changed and saved through the
    // server, so the server knows the new content before any build (a change reported only as a
    // watched file is picked up asynchronously, which raced with the build under load).
    if (!versions.has(uri) && !uri.includes('/src/test/')) {
      versions.set(uri, 1);
      server.notify('textDocument/didOpen', {
        textDocument: { uri, languageId: 'java', version: 1, text: next[uri] },
      });
    }
    const version = (versions.get(uri) || 1) + 1;
    versions.set(uri, version);
    server.notify('textDocument/didChange', {
      textDocument: { uri, version },
      contentChanges: [{ text: next[uri] }],
    });
    server.notify('textDocument/didSave', { textDocument: { uri } });
  }
}

function codes(diagnostics, uri) {
  return (diagnostics.get(uri) || []).map((d) => String(d.code));
}

function errors(diagnostics, uri) {
  return (diagnostics.get(uri) || []).filter((d) => d.severity === 1);
}

// A wait fails fast: a green run of the whole test takes about ten seconds.
async function until(condition, what, timeout = 20000) {
  const end = Date.now() + timeout;
  while (!condition()) {
    if (Date.now() > end) throw new Error(`Timed out: ${what}`);
    await new Promise((r) => setTimeout(r, 200));
  }
}
