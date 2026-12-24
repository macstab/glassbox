// The GlassBox code actions, without VS Code: which places to ask the language server about, and
// the edits it answers with. extension.js turns them into VS Code objects; the tests use them as
// they are.
'use strict';

// The "not visible" problems of the Eclipse compiler, as the Java language server reports them
// (diagnostic codes): field, method, constructor, type, and the constructors called implicitly.
const NOT_VISIBLE = new Set([
  '33554503', '67108965', '134217859', '16777219', '134217869', '134217872',
]);

// Text near the cursor that may hold reflective access GlassBox can rewrite; saves requests on all
// else. The names of ReflectionUsages.NAMES of the language server (ide/jdt-fixes), which it looks
// for in the whole unit, import included, and more: this sees only a window of three lines around
// the cursor, where a static import or a variable has hidden the name of the library, so the
// calls it leaves (setAccessible, invokeMethod, setInternalState, getInternalState) count too.
const REFLECTION =
  /ReflectionTestUtils|FieldUtils|MethodUtils|ConstructorUtils|Whitebox|getDeclared|getField|getMethod|getConstructor|forName|setAccessible|invokeMethod|setInternalState|getInternalState/;

// GlassBox's own declaration problems (glassbox.declarations) for a declaration that lacks
// attributes: a reason for an accepted conflict, or what the project's policy requires.
const MISSING_ATTRIBUTES = /^\[GB01(10|12|13)\]/;

// An element that @GlassBox opens (not @GlassBoxFor or @GlassBoxAudit), near the cursor: it may get an
// optional @GlassBoxAudit.
const OPENED_ELEMENT = /@(?:[\w$]+\s*\.\s*)*GlassBox\b/g;
const AUDIT_START = /@(?:[\w$]+\s*\.\s*)*GlassBoxAudit\b/g;

// The arguments of one of GlassBox's annotations, still open before the cursor.
const GLASSBOX_ARGUMENTS = /@(?:[\w$]+\s*\.\s*)*GlassBox(?:For|Audit)?\s*\(/g;

// The title of the optional audit (the language server answers with the same).
const AUDIT_TITLE = 'Add @GlassBoxAudit';

const COMMAND = 'glassbox.fixes';
const ANNOTATION_COMPLETIONS = 'glassbox.annotationCompletions';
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
  const near = around(text, offset, 3);
  if (!result.some((r) => r.kind === 'reflection') && REFLECTION.test(near)) {
    result.push({ kind: 'reflection', start: offset, length: 0 });
  }
  return result;
}

/**
 * The request for the optional {@code @GlassBoxAudit}, if the cursor is in the header of an element
 * that {@code @GlassBox} opens and no audit is near: read from the text alone, so the language
 * server is asked only when the action is resolved (chosen), not on every cursor move. The server
 * still decides what the edit is, and nothing if the text misled this check.
 *
 * @param text the text of the document
 * @param offset the offset of the cursor
 * @returns the request, or null where the audit is not offered
 */
function auditRequest(text, offset) {
  const from = Math.max(0, lineStart(text, offset, 3));
  const near = text.slice(from, offset + 'GlassBox'.length);
  let opened = -1;
  OPENED_ELEMENT.lastIndex = 0;
  for (let m = OPENED_ELEMENT.exec(near); m; m = OPENED_ELEMENT.exec(near)) {
    if (from + m.index <= offset) opened = from + m.index + m[0].length;
  }
  if (opened < 0 || endsHeader(text, opened, offset)) return null;
  // An audit counts only if its element's header reaches the cursor: the one of a neighbour does not.
  const window = text.slice(from, offset);
  AUDIT_START.lastIndex = 0;
  for (let m = AUDIT_START.exec(window); m; m = AUDIT_START.exec(window)) {
    if (!endsHeader(text, from + m.index, offset)) return null;
  }
  return { kind: 'audit', start: offset, length: 0 };
}

/**
 * Whether a brace or semicolon outside of parentheses, literals and comments lies between two
 * offsets: it ends the header of the element that the text before it opens.
 */
function endsHeader(text, start, end) {
  let depth = 0;
  for (let i = start; i < end; ) {
    const skipped = skipLiteral(text, i, end);
    if (skipped < 0) break;
    if (skipped > i) {
      i = skipped;
      continue;
    }
    const c = text[i];
    if (c === '(') depth++;
    else if (c === ')') depth--;
    else if (depth === 0 && (c === '{' || c === '}' || c === ';')) return true;
    i++;
  }
  return false;
}

/**
 * The end of the string, text block, char literal or comment that starts at {@code start}: its
 * braces, parentheses and semicolons are text, not code.
 *
 * @param text the text
 * @param start the offset to look at
 * @param limit the offset the text is read up to
 * @returns the offset after it ({@code limit} for a comment still open there), {@code start} if
 *     none starts there, or -1 for a literal still open at the limit
 */
function skipLiteral(text, start, limit) {
  if (text.startsWith('//', start)) {
    const end = text.indexOf('\n', start);
    return end < 0 ? limit : Math.min(end, limit);
  }
  if (text.startsWith('/*', start)) {
    const end = text.indexOf('*/', start + 2);
    return end < 0 ? limit : Math.min(end + 2, limit);
  }
  return text[start] === '"' || text[start] === '\'' ? endOfLiteral(text, start, limit) : start;
}

/**
 * The end of the string, text block or char literal whose opening quote is at {@code start}.
 *
 * @param text the text
 * @param start the offset of the opening quote
 * @param limit the offset the text is read up to
 * @returns the offset after the closing quote(s), or -1 if it is still open at the limit
 */
function endOfLiteral(text, start, limit) {
  const quote = text[start];
  const block = text.startsWith('"""', start);
  const quotes = block ? 3 : 1;
  for (let i = start + quotes; i < limit; i++) {
    const c = text[i];
    if (c === '\\') {
      i++;
    } else if (c === quote && (!block || text.startsWith('"""', i))) {
      return i + quotes;
    } else if (c === '\n' && !block) {
      return i;
    }
  }
  return -1;
}

/** The offset of the start of the line {@code lines} lines above the one with {@code offset}. */
function lineStart(text, offset, lines) {
  let start = text.lastIndexOf('\n', offset - 1) + 1;
  for (let i = 0; i < lines && start > 0; i++) {
    start = text.lastIndexOf('\n', start - 2) + 1;
  }
  return start;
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
 * Whether the cursor may be inside the arguments of a GlassBox annotation: one of them opens within
 * the last lines and is not closed. A cheap check that saves the request to the language server on
 * every keystroke elsewhere; the server reads the exact place.
 *
 * @param text the text of the document
 * @param offset the offset of the cursor
 */
function inGlassBoxArguments(text, offset) {
  const before = text.slice(Math.max(0, offset - 4000), offset);
  let open = -1;
  GLASSBOX_ARGUMENTS.lastIndex = 0;
  for (let m = GLASSBOX_ARGUMENTS.exec(before); m; m = GLASSBOX_ARGUMENTS.exec(before)) {
    open = m.index + m[0].length;
  }
  if (open < 0) return false;
  let depth = 1;
  for (let i = open; i < before.length; i++) {
    const skipped = skipLiteral(before, i, before.length);
    if (skipped < 0) return true;
    const c = before[i];
    if (skipped > i) {
      i = skipped - 1;
    } else if (c === '(') {
      depth++;
    } else if (c === ')' && --depth === 0) {
      return false;
    }
  }
  return true;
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

module.exports = { NOT_VISIBLE, MISSING_ATTRIBUTES, COMMAND, ANNOTATION_COMPLETIONS, DECLARATIONS, OPENED, USES, COMPLETIONS, inGlassBoxArguments, auditRequest, AUDIT_TITLE, REFLECTION_USAGES, REFLECTION_USAGE, dotBefore, completion, lensTitle, requests, commandArguments, apply, offsetAt };
