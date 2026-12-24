/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.regex.Pattern;

/**
 * A cheap textual check whether a Java source declares {@code @GlassBoxFor}, for {@link
 * LibraryFingerprint}: the IDE support cannot run the compiler-backed scan, it only has to know
 * whether a test file that changed since the library step may now need library copies.
 *
 * <p>Unicode escapes are translated first, as javac does before it reads a token, so an escaped
 * {@code @} or line break counts as one. Then comments, string literals, character literals and
 * text blocks are blanked and {@code @GlassBoxFor} (also qualified, also {@code @GlassBoxFor.List})
 * is searched. Why text is safe: a false positive (another annotation of that simple name) only
 * makes the IDE support warn and keep the original libraries, it never swaps a stale copy in.
 */
final class GlassBoxForText {

  private static final Pattern DECLARATION =
      Pattern.compile(
          "@\\s*(?:com\\s*\\.\\s*macstab\\s*\\.\\s*glassbox\\s*\\.\\s*api\\s*\\.\\s*)?"
              + "GlassBoxFor(?![\\p{L}\\p{N}_$])");

  private GlassBoxForText() {}

  /**
   * Whether the source declares the annotation outside comments and literals.
   *
   * @param source the content of a Java file
   * @return {@code true} if it does
   */
  static boolean declares(String source) {
    return DECLARATION.matcher(code(unescaped(source))).find();
  }

  /**
   * The source with its unicode escapes translated (JLS 3.3): a backslash starts one only after an
   * even number of backslashes, and an escape without four hex digits stays as written.
   */
  private static String unescaped(String source) {
    StringBuilder out = new StringBuilder(source.length());
    int length = source.length();
    int backslashes = 0;
    int i = 0;
    while (i < length) {
      char c = source.charAt(i);
      int digits = c == '\\' && backslashes % 2 == 0 ? hexStart(source, i + 1) : -1;
      if (digits >= 0) {
        out.append((char) Integer.parseInt(source, digits, digits + 4, 16));
        i = digits + 4;
        backslashes = 0;
      } else {
        out.append(c);
        backslashes = c == '\\' ? backslashes + 1 : 0;
        i++;
      }
    }
    return out.toString();
  }

  /** The index of the four hex digits after the {@code u}s at {@code from}, else {@code -1}. */
  private static int hexStart(String source, int from) {
    int i = from;
    while (i < source.length() && source.charAt(i) == 'u') {
      i++;
    }
    if (i == from || i + 4 > source.length()) {
      return -1;
    }
    for (int k = i; k < i + 4; k++) {
      if (Character.digit(source.charAt(k), 16) < 0) {
        return -1;
      }
    }
    return i;
  }

  /** The source with comments and the content of literals replaced by blanks. */
  private static String code(String source) {
    StringBuilder out = new StringBuilder(source.length());
    int length = source.length();
    int i = 0;
    while (i < length) {
      char c = source.charAt(i);
      if (source.startsWith("//", i)) {
        i = lineEnd(source, i);
        out.append(' ');
      } else if (source.startsWith("/*", i)) {
        int end = source.indexOf("*/", i + 2);
        i = end < 0 ? length : end + 2;
        out.append(' ');
      } else if (source.startsWith("\"\"\"", i)) {
        i = literalEnd(source, i + 3, "\"\"\"");
        out.append(' ');
      } else if (c == '"' || c == '\'') {
        i = Math.min(literalEnd(source, i + 1, String.valueOf(c)), lineEnd(source, i));
        out.append(' ');
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  private static int lineEnd(String source, int from) {
    int end = source.indexOf('\n', from);
    return end < 0 ? source.length() : end;
  }

  /** The index after the unescaped {@code close} at or after {@code from}, else the end. */
  private static int literalEnd(String source, int from, String close) {
    int i = from;
    while (i < source.length()) {
      if (source.charAt(i) == '\\') {
        i += 2;
      } else if (source.startsWith(close, i)) {
        return i + close.length();
      } else {
        i++;
      }
    }
    return source.length();
  }
}
