/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Comparator;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A finding of a rule.
 *
 * @param rule the rule
 * @param severity the effective severity, never {@link Severity#NONE}
 * @param element the display name of the element the finding is about
 * @param message the explanation, naming the class, the member and the reason
 * @param location where the finding is in the source code, {@code null} if it is not about source
 *     code or the source is unknown
 */
public record Diagnostic(
    RuleId rule,
    Severity severity,
    String element,
    String message,
    @Nullable SourceLocation location) {

  /** Orders diagnostics by element, then rule, then message, for deterministic reports. */
  public static final Comparator<Diagnostic> ORDER =
      Comparator.comparing(Diagnostic::element)
          .thenComparing(Diagnostic::rule)
          .thenComparing(Diagnostic::message);

  /**
   * Creates a diagnostic.
   *
   * @param rule the rule
   * @param severity the effective severity
   * @param element the element display name
   * @param message the explanation
   * @param location the source location, or {@code null}
   */
  public Diagnostic {
    Objects.requireNonNull(rule, "rule");
    Objects.requireNonNull(severity, "severity");
    Objects.requireNonNull(element, "element");
    Objects.requireNonNull(message, "message");
    if (severity == Severity.NONE) {
      throw new IllegalArgumentException("A reported diagnostic cannot have severity NONE");
    }
  }

  /**
   * Creates a diagnostic without source location.
   *
   * @param rule the rule
   * @param severity the effective severity
   * @param element the element display name
   * @param message the explanation
   */
  public Diagnostic(RuleId rule, Severity severity, String element, String message) {
    this(rule, severity, element, message, null);
  }

  /**
   * Formats the diagnostic as a single line: {@code [GB0301] element: message}, with the source
   * location first as javac does, {@code /src/com/acme/Calc.java:12: [GB0301] element: message}.
   *
   * @return the formatted diagnostic
   */
  public String format() {
    return (location == null ? "" : location + ": ") + "[" + rule + "] " + element + ": " + message;
  }

  @Override
  public String toString() {
    return format();
  }
}
