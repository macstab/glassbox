/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A list of {@link NamePattern}s. One matching entry is enough; an empty list matches nothing and
 * is treated as "no restriction" by callers.
 *
 * @param patterns the patterns, in declaration order
 */
public record PatternList(List<NamePattern> patterns) {

  /** The empty list. */
  public static final PatternList EMPTY = new PatternList(List.of());

  /**
   * Creates the list, copying the patterns.
   *
   * @param patterns the patterns
   */
  public PatternList {
    patterns = List.copyOf(patterns);
  }

  /**
   * Compiles templates, failing on the first invalid one.
   *
   * @param templates the templates
   * @return the list
   * @throws java.util.regex.PatternSyntaxException if a template does not compile
   */
  public static PatternList of(List<String> templates) {
    return new PatternList(templates.stream().map(NamePattern::of).toList());
  }

  /**
   * Tells whether the list is empty.
   *
   * @return {@code true} without patterns
   */
  public boolean isEmpty() {
    return patterns.isEmpty();
  }

  /**
   * Tells whether any pattern matches the whole input.
   *
   * @param input the name to test
   * @param context the placeholder values
   * @return {@code true} if one pattern matches
   */
  public boolean matchesAny(String input, PlaceholderContext context) {
    for (NamePattern pattern : patterns) {
      if (pattern.matches(input, context)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns the templates.
   *
   * @return the templates as written
   */
  public List<String> templates() {
    return patterns.stream().map(NamePattern::template).toList();
  }

  @Override
  public String toString() {
    return patterns.stream().map(NamePattern::template).collect(Collectors.joining(", ", "[", "]"));
  }
}
