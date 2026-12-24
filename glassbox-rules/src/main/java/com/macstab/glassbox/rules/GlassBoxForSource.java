/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The source text of {@code @GlassBoxFor} declarations, as the IDE plugins write them: the same
 * attribute order and the same patterns in every IDE.
 */
public final class GlassBoxForSource {

  /** Attributes whose values are lists of patterns, in the order they are written. */
  public static final List<String> PATTERN_ATTRIBUTES =
      List.of("methods", "fields", "constructors", "types");

  private GlassBoxForSource() {}

  /**
   * A pattern that matches exactly this name: the characters that are special in a regular
   * expression are escaped.
   *
   * @param name a member or type name
   * @return the pattern
   */
  public static String exactly(String name) {
    StringBuilder result = new StringBuilder();
    for (char c : name.toCharArray()) {
      if ("\\.[]{}()*+?^$|".indexOf(c) >= 0) {
        result.append('\\');
      }
      result.append(c);
    }
    return result.toString();
  }

  /**
   * A pattern for a constructor's parameter list, for example {@code \(java\.lang\.String, int\)}:
   * the form the build matches, the source parameter list, so the enclosing instance of an inner
   * member class's constructor is not part of it, and a varargs parameter is an array ({@code
   * java.lang.String[]}).
   *
   * @param parameterTypes the source names of the erased source parameter types
   * @return the pattern
   */
  public static String constructor(List<String> parameterTypes) {
    return exactly("(" + String.join(", ", parameterTypes) + ")");
  }

  /**
   * A declaration under construction: the pattern lists and the other attributes, as source text.
   */
  public static final class Declaration {
    private final Map<String, List<String>> patterns = new LinkedHashMap<>();
    private final Map<String, String> others = new LinkedHashMap<>();

    /** Creates an empty declaration. */
    public Declaration() {}

    /**
     * Adds a pattern to a list attribute, unless it is there.
     *
     * @param attribute {@code methods}, {@code fields}, {@code constructors} or {@code types}
     * @param pattern the pattern
     * @return this declaration
     */
    public Declaration pattern(String attribute, String pattern) {
      List<String> list = patterns.computeIfAbsent(attribute, k -> new ArrayList<>());
      if (!list.contains(pattern)) {
        list.add(pattern);
      }
      return this;
    }

    /**
     * Sets another attribute to its source text, for example {@code type} to {@code Client.class}.
     *
     * @param attribute the attribute
     * @param sourceText the value as source text
     * @return this declaration
     */
    public Declaration attribute(String attribute, String sourceText) {
      others.put(attribute, sourceText);
      return this;
    }

    /**
     * Tells whether a declaration selects nothing, so it opens every member already.
     *
     * @return {@code true} without patterns
     */
    public boolean selectsAll() {
      return patterns.values().stream().allMatch(List::isEmpty);
    }

    /**
     * Writes the annotation.
     *
     * @param annotationName the name to write, simple or qualified
     * @return the source text, for example {@code @GlassBoxFor(fields = "retries")}
     */
    public String toSource(String annotationName) {
      List<String> attributes = new ArrayList<>();
      for (String name : List.of("type", "typeName")) {
        if (others.containsKey(name)) {
          attributes.add(name + " = " + others.get(name));
        }
      }
      for (String name : PATTERN_ATTRIBUTES) {
        List<String> items = patterns.get(name);
        if (items == null || items.isEmpty()) {
          continue;
        }
        Set<String> unique = new LinkedHashSet<>(items);
        String values =
            unique.stream().map(GlassBoxForSource::literal).collect(Collectors.joining(", "));
        attributes.add(name + " = " + (unique.size() == 1 ? values : "{" + values + "}"));
      }
      others.forEach((name, text) -> {
        if (!name.equals("type") && !name.equals("typeName")) {
          attributes.add(name + " = " + text);
        }
      });
      return "@"
          + annotationName
          + (attributes.isEmpty() ? "" : "(" + String.join(", ", attributes) + ")");
    }
  }

  /**
   * A Java string literal.
   *
   * @param text the value
   * @return the literal, quoted and escaped
   */
  public static String literal(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
  }
}
