/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;

/**
 * What completion offers inside the arguments of GlassBox's own annotations, where the IDE's Java
 * completion knows no better than a string or a constant of any type: the {@code accept} conflicts
 * of {@code @GlassBox} and {@code @GlassBoxFor}, the {@code risk} constants of
 * {@code @GlassBoxAudit} and the versions for {@code until}. Works on the text, so it also reads
 * the half written annotation of the moment the author asks for completion, which the compiler has
 * not parsed yet.
 */
public final class AnnotationCompletions {

  /** Qualified name of the {@code Conflict} that {@code @GlassBoxFor} accepts. */
  private static final String CONFLICT = "com.macstab.glassbox.api.Conflict";

  /** The start of an argument list: {@code @GlassBox(}, with a qualifier if written. */
  private static final Pattern ANNOTATION =
      Pattern.compile(
          "@((?:[A-Za-z_$][\\w$]*\\s*\\.\\s*)*)(GlassBoxFor|GlassBoxAudit|GlassBox)\\s*\\(");

  /** How far back an annotation's opening parenthesis is looked for. */
  private static final int WINDOW = 4000;

  /**
   * One suggestion.
   *
   * @param label what the list shows
   * @param text what replaces the text from {@link Completions#replaceStart()} to the cursor
   */
  public record Item(String label, String text) {}

  /**
   * The suggestions at a place.
   *
   * @param replaceStart where the text the suggestions replace begins; it ends at the cursor
   * @param items the suggestions, in the order to show
   */
  public record Completions(int replaceStart, List<Item> items) {

    /** No suggestions here. */
    static final Completions NONE = new Completions(0, List.of());
  }

  private AnnotationCompletions() {}

  /**
   * The suggestions at the cursor.
   *
   * @param source the text of the unit
   * @param offset the cursor's offset
   * @param policy the project's policy: its version is the base of the {@code until} versions
   * @return the suggestions, none outside the arguments of a GlassBox annotation
   */
  public static Completions at(String source, int offset, Policy policy) {
    Matcher matcher = ANNOTATION.matcher(source).region(Math.max(0, offset - WINDOW), offset);
    int found = -1;
    String qualifier = "";
    String name = "";
    int open = -1;
    while (matcher.find()) {
      found = matcher.start();
      qualifier = matcher.group(1).replaceAll("\\s+", "");
      name = matcher.group(2);
      open = matcher.end();
    }
    if (found < 0) {
      return Completions.NONE;
    }
    State state = scan(source, open, offset);
    if (state == null) {
      return Completions.NONE;
    }
    if (state.stringStart >= 0) {
      return "until".equals(state.attribute) && name.equals("GlassBox")
          ? untilVersions(
              state.stringStart + 1, source.substring(state.stringStart + 1, offset), policy)
          : Completions.NONE;
    }
    int tokenStart = tokenStart(source, offset);
    String typed = source.substring(tokenStart, offset);
    if (state.attribute != null) {
      return valueConstants(source, name, qualifier, state.attribute, tokenStart, typed);
    }
    return attributeNames(source, open, name, qualifier, tokenStart, typed);
  }

  private static Completions untilVersions(int start, String typed, Policy policy) {
    List<Item> items = new ArrayList<>();
    for (String version : OpeningSuggestions.untilVersions(policy.projectVersion())) {
      if (version.startsWith(typed)) {
        items.add(new Item(version, version));
      }
    }
    return new Completions(start, items);
  }

  /** The constants offered after {@code accept =} and {@code risk =}. */
  private static Completions valueConstants(
      String source,
      String annotation,
      String qualifier,
      String attribute,
      int tokenStart,
      String typed) {
    List<Item> items = new ArrayList<>();
    if (attribute.equals("accept") && !annotation.equals("GlassBoxAudit")) {
      for (String constant : conflicts(source, annotation, qualifier)) {
        add(items, constant, typed);
      }
    } else if (attribute.equals("risk") && annotation.equals("GlassBoxAudit")) {
      for (String risk : OpeningSuggestions.RISKS) {
        add(items, qualifier + annotation + "." + risk, typed);
      }
    }
    return new Completions(tokenStart, items);
  }

  /** The attributes offered where one starts: the conflicts to accept, as a whole attribute. */
  private static Completions attributeNames(
      String source, int open, String annotation, String qualifier, int tokenStart, String typed) {
    List<Item> items = new ArrayList<>();
    if (!annotation.equals("GlassBoxAudit") && !declares(source, open, "accept")) {
      for (String constant : conflicts(source, annotation, qualifier)) {
        String text = "accept = " + constant;
        if (text.startsWith(typed)) {
          items.add(new Item(text, text));
        }
      }
    }
    return new Completions(tokenStart, items);
  }

  /** {@code GlassBox.OVERRIDE}, {@code GlassBox.FRAMEWORK}, or the {@code Conflict} constants. */
  private static List<String> conflicts(String source, String annotation, String qualifier) {
    String owner =
        annotation.equals("GlassBox") ? qualifier + "GlassBox" : conflictName(source, qualifier);
    List<String> constants = new ArrayList<>();
    for (ConflictKind kind : ConflictKind.values()) {
      if (kind == ConflictKind.OVERRIDE || kind == ConflictKind.FRAMEWORK) {
        constants.add(owner + "." + kind.name());
      }
    }
    return constants;
  }

  /** How {@code Conflict} is written here: simple if imported or next to the annotation. */
  private static String conflictName(String source, String qualifier) {
    if (!qualifier.isEmpty()) {
      return qualifier + "Conflict";
    }
    boolean imported =
        source.contains("import " + CONFLICT + ";")
            || source.contains(
                "import " + CONFLICT.substring(0, CONFLICT.lastIndexOf('.')) + ".*;");
    return imported ? "Conflict" : CONFLICT;
  }

  private static void add(List<Item> items, String text, String typed) {
    if (text.startsWith(typed)) {
      items.add(new Item(text, text));
    }
  }

  /** Whether the argument list that opens at {@code open} names {@code attribute}. */
  private static boolean declares(String source, int open, String attribute) {
    int depth = 1;
    StringBuilder code = new StringBuilder();
    for (int i = open; i < source.length(); i++) {
      char c = source.charAt(i);
      if (c == '"') {
        // A string or text block names no attribute: leave its content out.
        int end = endOfString(source, i, source.length());
        if (end < 0) {
          break;
        }
        i = end - 1;
        code.append(' ');
        continue;
      }
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth == 0) {
        break;
      }
      code.append(c);
    }
    return Pattern.compile("\\b" + attribute + "\\s*=").matcher(code).find();
  }

  /**
   * The end of the string or text block whose opening quote is at {@code start}.
   *
   * @return the offset after its closing quote(s), or -1 if it is still open at {@code limit}
   */
  private static int endOfString(String source, int start, int limit) {
    boolean block = source.startsWith("\"\"\"", start);
    int quotes = block ? 3 : 1;
    for (int i = start + quotes; i < limit; i++) {
      char c = source.charAt(i);
      if (c == '\\') {
        i++;
      } else if (c == '"' && (!block || source.startsWith("\"\"\"", i))) {
        return i + quotes;
      } else if (c == '\n' && !block) {
        return i;
      }
    }
    return -1;
  }

  /** The start of the identifier or qualified name that ends at {@code offset}. */
  private static int tokenStart(String source, int offset) {
    int start = offset;
    while (start > 0
        && (Character.isJavaIdentifierPart(source.charAt(start - 1))
            || source.charAt(start - 1) == '.')) {
      start--;
    }
    return start;
  }

  /** Where the cursor is in an argument list: the attribute whose value it is in, or none. */
  private record State(String attribute, int stringStart) {}

  /**
   * Reads the argument list from just after its {@code (} to the cursor.
   *
   * @return the state, or {@code null} if the list is closed before the cursor
   */
  private static State scan(String source, int open, int offset) {
    int depth = 1;
    int braces = 0;
    int stringStart = -1;
    String attribute = null;
    String lastWord = null;
    StringBuilder word = new StringBuilder();
    for (int i = open; i < offset; i++) {
      char c = source.charAt(i);
      if (Character.isJavaIdentifierPart(c)) {
        word.append(c);
        continue;
      }
      if (word.length() > 0) {
        lastWord = word.toString();
        word.setLength(0);
      }
      switch (c) {
        case '"' -> {
          int end = endOfString(source, i, offset);
          if (end < 0) {
            stringStart = i;
            if (source.startsWith("\"\"\"", i)) {
              // Free text, never a value to complete.
              attribute = null;
            }
            i = offset;
          } else {
            i = end - 1;
          }
        }
        case '(' -> depth++;
        case ')' -> {
          if (--depth == 0) {
            return null;
          }
        }
        case '{' -> braces++;
        case '}' -> braces--;
        case ',' -> {
          if (depth == 1 && braces == 0) {
            attribute = null;
          }
        }
        case '=' -> {
          if (depth == 1 && braces == 0 && lastWord != null) {
            attribute = lastWord;
          }
        }
        default -> {}
      }
    }
    return depth == 1 ? new State(attribute, stringStart) : null;
  }
}
