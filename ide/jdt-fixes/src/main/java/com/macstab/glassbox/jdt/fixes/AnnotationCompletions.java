/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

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

  /** An import of a {@code Conflict}, or the declaration of one: not GlassBox's own. */
  private static final Pattern OTHER_CONFLICT =
      Pattern.compile(
          "(?m)^\\s*import\\s+(?:static\\s+)?[\\w.]*\\.Conflict\\s*;|\\b(?:class|interface|enum|record)\\s+Conflict\\b");

  /** An import declaration, with the rest of its line. */
  private static final Pattern IMPORT = Pattern.compile("(?m)^[ \\t]*import\\s[^;]*;[^\\n]*\\n?");

  /** The package declaration, with the rest of its line. */
  private static final Pattern PACKAGE = Pattern.compile("(?m)^[ \\t]*package\\s[^;]*;[^\\n]*\\n?");

  /** How far back an annotation's opening parenthesis is looked for. */
  private static final int WINDOW = 4000;

  /**
   * One suggestion.
   *
   * @param label what the list shows
   * @param text what replaces the text from {@link Completions#replaceStart()} to the cursor; it
   *     compiles with no other edit
   * @param shortText the same with the simple name of the type that {@code importName} brings in,
   *     or {@code null} where {@code text} is as short as it gets
   * @param importName the type to import for {@code shortText} to compile, or {@code null}; a
   *     client that can edit elsewhere than at the cursor inserts {@code shortText} and the import
   *     (see {@link #importInsertion}), any other inserts {@code text}
   */
  public record Item(
      String label, String text, @Nullable String shortText, @Nullable String importName) {

    /**
     * A suggestion that needs no import.
     *
     * @param label what the list shows
     * @param text what replaces the text up to the cursor
     */
    public Item(String label, String text) {
      this(label, text, null, null);
    }
  }

  /**
   * A text to insert into the unit.
   *
   * @param offset where
   * @param text what
   */
  public record Insertion(int offset, String text) {}

  /** A conflict constant: how it is written, and the import that lets it be written shorter. */
  private record Constant(String text, @Nullable String shortText, @Nullable String importName) {}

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
      for (Constant constant : conflicts(source, annotation, qualifier)) {
        add(items, "", constant, typed);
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
      for (Constant constant : conflicts(source, annotation, qualifier)) {
        add(items, "accept = ", constant, typed);
      }
    }
    return new Completions(tokenStart, items);
  }

  /** {@code GlassBox.OVERRIDE}, {@code GlassBox.FRAMEWORK}, or the {@code Conflict} constants. */
  private static List<Constant> conflicts(String source, String annotation, String qualifier) {
    boolean glassBox = annotation.equals("GlassBox");
    String owner = glassBox ? qualifier + "GlassBox" : conflictName(source, qualifier);
    // Written in full, the simple name can be imported, unless the unit has another Conflict.
    boolean importable = owner.equals(CONFLICT) && !hasOtherConflict(source);
    List<Constant> constants = new ArrayList<>();
    for (ConflictKind kind : List.of(ConflictKind.OVERRIDE, ConflictKind.FRAMEWORK)) {
      String name = kind.name();
      constants.add(
          importable
              ? new Constant(owner + "." + name, "Conflict." + name, CONFLICT)
              : new Constant(owner + "." + name, null, null));
    }
    return constants;
  }

  /** Whether the unit imports or declares a {@code Conflict} that is not GlassBox's. */
  private static boolean hasOtherConflict(String source) {
    return OTHER_CONFLICT.matcher(source).find();
  }

  /**
   * Where the import of a type goes: after the last import, else after the package declaration,
   * else to the top of the unit.
   *
   * @param source the text of the unit
   * @param qualifiedName the type to import
   * @return the insertion
   */
  public static Insertion importInsertion(String source, String qualifiedName) {
    String line = "import " + qualifiedName + ";\n";
    int end = lastEnd(IMPORT, source);
    if (end >= 0) {
      return new Insertion(end, line);
    }
    end = lastEnd(PACKAGE, source);
    return end >= 0 ? new Insertion(end, "\n" + line) : new Insertion(0, line + "\n");
  }

  /** The offset after the line of the last match, or -1 if there is none. */
  private static int lastEnd(Pattern pattern, String source) {
    int end = -1;
    Matcher matcher = pattern.matcher(source);
    while (matcher.find()) {
      end = matcher.end();
    }
    return end;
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

  /** A conflict constant after {@code prefix}: short, with its import, where one can be made. */
  private static void add(List<Item> items, String prefix, Constant constant, String typed) {
    String text = prefix + constant.text();
    if (!text.startsWith(typed)) {
      return;
    }
    if (constant.importName() == null) {
      items.add(new Item(text, text));
    } else {
      String shortText = prefix + constant.shortText();
      items.add(new Item(shortText, text, shortText, constant.importName()));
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

  /**
   * The start of the identifier or qualified name that ends at {@code offset}; never before the
   * {@code (} of the argument list the cursor is in, which stops the walk.
   */
  private static int tokenStart(String source, int offset) {
    int start = offset;
    while (Character.isJavaIdentifierPart(source.charAt(start - 1))
        || source.charAt(start - 1) == '.') {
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
