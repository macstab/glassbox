/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A regular expression with placeholders, matched against the whole input.
 *
 * <p>Placeholders are {@code {package}}, {@code {class}}, {@code {outer}}, {@code {fqcn}}, {@code
 * {member}} and {@code {module}}. They are replaced with quoted literal values before the pattern
 * is compiled, so a value such as {@code com.acme} never acts as a wildcard. Each value is one
 * group, so a quantifier after a placeholder repeats the whole value, and an empty value, such as
 * the package of a class in the unnamed package, still compiles. Anything else in braces, for
 * example the quantifier in {@code \d{2}}, is left to the regex engine.
 */
public final class NamePattern {

  private static final Pattern PLACEHOLDER =
      Pattern.compile("\\{(package|class|outer|fqcn|member|module)}");

  private static final PlaceholderContext SAMPLE =
      new PlaceholderContext("p", "C", "O", "p.O.C", "m", "mod");

  /** The cache is emptied when it holds this many expressions, so it never grows without bound. */
  private static final int MAX_CACHED = 256;

  private final String template;

  /** Compiled expressions by substituted text: the values of one run repeat for every access. */
  private final Map<String, Pattern> compiled = new ConcurrentHashMap<>();

  private NamePattern(String template) {
    this.template = template;
  }

  /**
   * Creates a pattern after checking that it compiles.
   *
   * @param template the regular expression with placeholders
   * @return the pattern
   * @throws PatternSyntaxException if the expression does not compile
   */
  public static NamePattern of(String template) {
    Objects.requireNonNull(template, "template");
    Pattern.compile(substitute(template, SAMPLE));
    return new NamePattern(template);
  }

  /**
   * Checks a template without throwing.
   *
   * @param template the regular expression with placeholders
   * @return the error description, or empty if the template is valid
   */
  public static Optional<String> validate(String template) {
    try {
      of(template);
      return Optional.empty();
    } catch (PatternSyntaxException e) {
      return Optional.of(e.getDescription() + " near index " + e.getIndex());
    }
  }

  /**
   * Tells whether the pattern matches the whole input.
   *
   * @param input the name to test
   * @param context the placeholder values
   * @return {@code true} on a full match
   */
  public boolean matches(String input, PlaceholderContext context) {
    String expression = substitute(template, context);
    Pattern pattern = compiled.get(expression);
    if (pattern == null) {
      if (compiled.size() >= MAX_CACHED) {
        compiled.clear();
      }
      pattern = Pattern.compile(expression);
      compiled.put(expression, pattern);
    }
    return pattern.matcher(input).matches();
  }

  /** The number of compiled expressions held; for tests. */
  int cachedExpressions() {
    return compiled.size();
  }

  /**
   * Returns the template as written.
   *
   * @return the template
   */
  public String template() {
    return template;
  }

  private static String substitute(String template, PlaceholderContext context) {
    Map<String, String> values =
        Map.of(
            "package", context.packageName(),
            "class", context.className(),
            "outer", context.outerName(),
            "fqcn", context.fqcn(),
            "member", context.memberName(),
            "module", context.moduleName());
    Matcher matcher = PLACEHOLDER.matcher(template);
    StringBuilder result = new StringBuilder();
    while (matcher.find()) {
      String quoted = "(?:" + Pattern.quote(values.get(matcher.group(1))) + ")";
      matcher.appendReplacement(result, Matcher.quoteReplacement(quoted));
    }
    matcher.appendTail(result);
    return result.toString();
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof NamePattern that && template.equals(that.template);
  }

  @Override
  public int hashCode() {
    return template.hashCode();
  }

  @Override
  public String toString() {
    return template;
  }
}
