// The GlassBox code actions, without VS Code: which places to ask the language server about, and
// the edits it answers with. extension.js turns them into VS Code objects; the tests use them as
// they are.
'use strict';

// The "not visible" problems of the Eclipse compiler, as the Java language server reports them
// (diagnostic codes): field, method, constructor, type, and the constructors called implicitly.
const NOT_VISIBLE = new Set([
  '33554503', '67108965', '134217859', '16777219', '134217869', '134217872',
]);

// A document that may hold reflective access GlassBox can rewrite; saves requests on all others.
// The whole document counts: the lookup (getDeclaredField) and the use (field.getInt) are often on
// different lines.
const REFLECTION =
  /getDeclared(Field|Method|Constructor)|setAccessible|ReflectionTestUtils|Whitebox|FieldUtils|MethodUtils|getField\(|invokeMethod|setInternalState|getInternalState/;

// GlassBox's own declaration problems (glassbox.declarations) for a declaration that lacks
// attributes: a reason for an accepted conflict, or what the project's policy requires.
const MISSING_ATTRIBUTES = /^\[GB01(10|12)\]/;

const COMMAND = 'glassbox.fixes';
const DECLARATIONS = 'glassbox.declarations';
const OPENED = 'glassbox.opened';
const USES = 'glassbox.uses';
const COMPLETIONS = 'glassbox.completions';
const REFLECTION_USAGES = 'glassbox.reflectionUsages';
// The code of the diagnostics of "GlassBox: Find reflection usages": each asks for the rewrite.
const REFLECTION_USAGE = 'reflection';

/**
 * The requests for the code actions at a place.
 *
 * @param diagnostics the diagnostics at the place: {code, message, start, end} with offsets
 * @param offset the offset of the cursor
 * @param text the text of the document
 * @returns the arguments of the language server command, one list per request
 */
function requests(diagnostics, offset, text) {
  const result = [];
  for (const diagnostic of diagnostics) {
    const code = typeof diagnostic.code === 'object' ? diagnostic.code.value : diagnostic.code;
    const place = { start: diagnostic.start, length: diagnostic.end - diagnostic.start };
    if (NOT_VISIBLE.has(String(code))) {
      result.push({ kind: 'access', ...place });
    } else if (code === REFLECTION_USAGE && !result.some((r) => r.kind === 'reflection')) {
      result.push({ kind: 'reflection', start: diagnostic.start, length: 0 });
    } else if (MISSING_ATTRIBUTES.test(diagnostic.message || '')
        && !result.some((r) => r.kind === 'attributes' && r.start === place.start)) {
      // One fix adds every missing attribute of the annotation.
      result.push({ kind: 'attributes', ...place });
    }
  }
  if (!result.some((r) => r.kind === 'reflection') && REFLECTION.test(around(text, offset, 3))) {
    result.push({ kind: 'reflection', start: offset, length: 0 });
  }
  return result;
}

/**
 * The text from up to {@code lines} lines above {@code offset} to up to {@code lines} lines below
 * it: the whole document is a request on every keystroke otherwise, most of it far from the
 * cursor.
 *
 * @param text the document's text
 * @param offset the cursor's offset
 * @param lines how many lines to keep on each side
 * @returns the text of that window
 */
function around(text, offset, lines) {
  const all = text.split('\n');
  let pos = 0;
  let current = 0;
  for (; current < all.length - 1; current++) {
    pos += all[current].length + 1;
    if (pos > offset) break;
  }
  const from = Math.max(0, current - lines);
  const to = Math.min(all.length - 1, current + lines);
  return all.slice(from, to + 1).join('\n');
}

/**
 * The arguments of the language server command for a request.
 *
 * @param uri the document URI
 * @param request a request of {@link requests}
 */
function commandArguments(uri, request) {
  return [uri, request.start, request.length, request.kind];
}

/**
 * Applies the changes of a fix to texts, as VS Code applies a workspace edit: for each file, the
 * edits of the fix at once, from the end, so earlier edits keep their positions.
 *
 * @param texts the text of each URI
 * @param fix a fix of the language server: {title, changes: [{uri, range, newText}]}
 * @returns the new texts
 */
function apply(texts, fix) {
  const result = { ...texts };
  const byUri = new Map();
  for (const change of fix.changes) {
    if (!byUri.has(change.uri)) byUri.set(change.uri, []);
    byUri.get(change.uri).push(change);
  }
  for (const [uri, changes] of byUri) {
    let text = result[uri];
    if (text === undefined) throw new Error(`GlassBox: no text for ${uri}`);
    const placed = changes
      .map((change) => ({
        start: offsetAt(text, change.range.start),
        end: offsetAt(text, change.range.end),
        newText: change.newText,
      }))
      .sort((a, b) => b.start - a.start);
    for (const change of placed) {
      text = text.slice(0, change.start) + change.newText + text.slice(change.end);
    }
    result[uri] = text;
  }
  return result;
}

/** The offset of an LSP position in a text. */
function offsetAt(text, position) {
  let line = 0;
  let i = 0;
  while (line < position.line && i < text.length) {
    const c = text[i++];
    if (c === '\n' || (c === '\r' && text[i] !== '\n')) line++;
  }
  return i + position.character;
}

/**
 * The dot a member completion starts after: the cursor stands behind {@code calc.} or
 * {@code calc.st}.
 *
 * @param text the text of the document
 * @param offset the offset of the cursor
 * @returns the offset of the dot, or -1 if the cursor is not after one
 */
function dotBefore(text, offset) {
  let i = offset;
  while (i > 0 && /[\p{L}\p{N}_$]/u.test(text[i - 1])) i--;
  return i > 0 && text[i - 1] === '.' ? i - 1 : -1;
}

/**
 * How a member GlassBox can open is shown in completion: its name, the parameters of a method, and
 * what choosing it does.
 *
 * @param item a member of the language server: {name, method, parameters, type, how}
 * @returns {label, detail, description, insertText} where insertText is a snippet for a method
 */
function completion(item) {
  const name = escapeSnippet(item.name);
  return {
    label: item.name,
    detail: item.parameters,
    description: `${item.type}  (not opened: choosing it opens it with ${item.how})`,
    insertText: item.method ? `${name}(${item.parameters === '()' ? '' : '$0'})` : name,
  };
}

/** Escapes {@code $}, {@code }} and {@code \}, syntax in a {@code SnippetString}, in a name. */
function escapeSnippet(text) {
  return text.replace(/[\\$}]/g, '\\$&');
}

/** The title of the lens over an opened member, with its uses in tests. */
function lensTitle(message, uses) {
  return `${message} · ${uses === 1 ? '1 use' : `${uses} uses`} in tests`;
}

module.exports = { NOT_VISIBLE, MISSING_ATTRIBUTES, COMMAND, DECLARATIONS, OPENED, USES, COMPLETIONS, REFLECTION_USAGES, REFLECTION_USAGE, dotBefore, completion, lensTitle, requests, commandArguments, apply, offsetAt };
