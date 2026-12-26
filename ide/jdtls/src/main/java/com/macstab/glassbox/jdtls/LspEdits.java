/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.text.edits.MalformedTreeException;
import org.eclipse.text.edits.TextEdit;

/**
 * An Eclipse text edit as one LSP text edit: the changed region between the old and the new text,
 * with line and character positions (UTF-16 code units, as Java strings count them).
 */
final class LspEdits {

  private LspEdits() {}

  /**
   * The LSP text edit of an Eclipse edit.
   *
   * @param source the text before
   * @param edit the edit
   * @return {@code range} and {@code newText}; {@code null} if nothing changes
   */
  static Map<String, Object> of(String source, TextEdit edit) {
    return between(source, applied(source, edit));
  }

  /**
   * As {@link #of}, with the empty values the author has to fill as tab stops: {@code snippet} is
   * {@code newText} in LSP snippet syntax, {@code $1} in the first value, {@code $2} in the next.
   *
   * @param source the text before
   * @param edit the edit
   * @param placeholders the offsets of the values in the text after
   * @return {@code range}, {@code newText} and {@code snippet}
   */
  static Map<String, Object> withPlaceholders(
      String source, TextEdit edit, List<Integer> placeholders) {
    String after = applied(source, edit);
    Map<String, Object> result = between(source, after);
    int start = commonPrefix(source, after);
    String newText = (String) result.get("newText");
    StringBuilder snippet = new StringBuilder();
    int from = 0;
    int stop = 1;
    for (int placeholder : placeholders) {
      int at = placeholder - start;
      if (at < from || at > newText.length()) {
        continue;
      }
      snippet.append(escape(newText.substring(from, at))).append('$').append(stop++);
      from = at;
    }
    result.put("snippet", snippet.append(escape(newText.substring(from))).toString());
    return result;
  }

  /** Escapes {@code $}, {@code }} and {@code \}, syntax in a snippet. */
  private static String escape(String text) {
    return text.replaceAll("([\\\\$}])", "\\\\$1");
  }

  private static String applied(String source, TextEdit edit) {
    Document document = new Document(source);
    try {
      edit.copy().apply(document);
    } catch (MalformedTreeException | BadLocationException e) {
      throw new IllegalStateException("GlassBox: the edit does not fit the text", e);
    }
    return document.get();
  }

  private static int commonPrefix(String before, String after) {
    int start = 0;
    int limit = Math.min(before.length(), after.length());
    while (start < limit && before.charAt(start) == after.charAt(start)) {
      start++;
    }
    return start;
  }

  /**
   * The LSP text edit that turns one text into another.
   *
   * @param before the old text
   * @param after the new text
   * @return {@code range} and {@code newText}
   */
  static Map<String, Object> between(String before, String after) {
    int start = commonPrefix(before, after);
    int endBefore = before.length();
    int endAfter = after.length();
    while (endBefore > start
        && endAfter > start
        && before.charAt(endBefore - 1) == after.charAt(endAfter - 1)) {
      endBefore--;
      endAfter--;
    }
    Map<String, Object> range = new LinkedHashMap<>();
    range.put("start", position(before, start));
    range.put("end", position(before, endBefore));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("range", range);
    result.put("newText", after.substring(start, endAfter));
    return result;
  }

  /** The LSP position of an offset; lines end at {@code \n}, {@code \r\n} or {@code \r}. */
  static Map<String, Object> position(String text, int offset) {
    int line = 0;
    int lineStart = 0;
    for (int i = 0; i < offset; i++) {
      char c = text.charAt(i);
      if (c == '\n' || (c == '\r' && (i + 1 >= text.length() || text.charAt(i + 1) != '\n'))) {
        line++;
        lineStart = i + 1;
      }
    }
    Map<String, Object> position = new LinkedHashMap<>();
    position.put("line", line);
    position.put("character", offset - lineStart);
    return position;
  }

  /** The offset of an LSP position; the inverse of {@link #position}. */
  static int offset(String text, int line, int character) {
    int currentLine = 0;
    int i = 0;
    while (currentLine < line && i < text.length()) {
      char c = text.charAt(i);
      i++;
      if (c == '\n' || (c == '\r' && (i >= text.length() || text.charAt(i) != '\n'))) {
        currentLine++;
      }
    }
    return Math.min(i + character, text.length());
  }
}
