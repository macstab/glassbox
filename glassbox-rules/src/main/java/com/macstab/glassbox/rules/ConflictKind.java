/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Locale;
import java.util.Optional;

/** Conflicts that can be accepted for a single declaration. */
public enum ConflictKind {
  /** Opening a method changes virtual dispatch ({@link RuleId#GB0301}). */
  OVERRIDE(RuleId.GB0301),
  /** The element or its class carries a framework annotation ({@link RuleId#GB0302}). */
  FRAMEWORK(RuleId.GB0302);

  private final RuleId rule;

  ConflictKind(RuleId rule) {
    this.rule = rule;
  }

  /**
   * Returns the rule this conflict belongs to.
   *
   * @return the rule
   */
  public RuleId rule() {
    return rule;
  }

  /**
   * Parses a conflict kind, case-insensitive.
   *
   * @param value the value, for example {@code override}
   * @return the conflict kind, or empty if invalid
   */
  public static Optional<ConflictKind> parse(String value) {
    for (ConflictKind kind : values()) {
      if (kind.name().equals(value.toUpperCase(Locale.ROOT))) {
        return Optional.of(kind);
      }
    }
    return Optional.empty();
  }
}
