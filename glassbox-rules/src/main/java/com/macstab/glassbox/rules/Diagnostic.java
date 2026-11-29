/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Comparator;
import java.util.Objects;

/**
 * A finding of a rule.
 *
 * @param rule the rule
 * @param severity the effective severity, never {@link Severity#NONE}
 * @param element the display name of the element the finding is about
 * @param message the explanation, naming the class, the member and the reason
 */
public record Diagnostic(RuleId rule, Severity severity, String element, String message) {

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
   * Formats the diagnostic as a single line: {@code [GB0301] element: message}.
   *
   * @return the formatted diagnostic
   */
  public String format() {
    return "[" + rule + "] " + element + ": " + message;
  }

  @Override
  public String toString() {
    return format();
  }
}
